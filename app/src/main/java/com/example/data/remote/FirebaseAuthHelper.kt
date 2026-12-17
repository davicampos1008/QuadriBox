package com.example.data.remote

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import com.example.R
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/**
 * Unwraps any Compose / ContextWrapper chain safely to locate the host Activity
 * required by Jetpack Credential Manager.
 */
tailrec fun Context?.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}

sealed interface GoogleSignInOutcome {
    data class Success(val user: FirebaseUser) : GoogleSignInOutcome
    data object Cancelled : GoogleSignInOutcome
    data class Error(val message: String) : GoogleSignInOutcome
}

object FirebaseAuthHelper {
    private const val TAG = "QuadriBoxAuth"

    fun isFirebaseConfigured(context: Context): Boolean =
        runCatching { FirebaseApp.getApps(context.applicationContext).isNotEmpty() }
            .getOrDefault(false)

    fun currentUserOrNull(context: Context): FirebaseUser? {
        if (!isFirebaseConfigured(context)) return null
        return runCatching { Firebase.auth.currentUser }.getOrNull()
    }

    fun authStateFlow(context: Context): Flow<FirebaseUser?> = callbackFlow {
        if (!isFirebaseConfigured(context)) {
            trySend(null)
            awaitClose { }
            return@callbackFlow
        }
        val listener = FirebaseAuth.AuthStateListener { auth ->
            trySend(auth.currentUser)
        }
        Firebase.auth.addAuthStateListener(listener)
        awaitClose { Firebase.auth.removeAuthStateListener(listener) }
    }

    /**
     * Silent startup auto sign-in for returning users who already authorized QuadriBox.
     * Uses GetGoogleIdOption in its own dedicated request (1 option per GetCredentialRequest).
     */
    suspend fun attemptAutoSignIn(context: Context): FirebaseUser? {
        if (!isFirebaseConfigured(context)) return null
        Firebase.auth.currentUser?.let { return it }
        val activity = context.findHostActivity() ?: return null
        val webClientId = runCatching { context.getString(R.string.default_web_client_id) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: return null

        val credentialManager = CredentialManager.create(activity)
        val googleIdOption = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(true)
            .setServerClientId(webClientId)
            .setAutoSelectEnabled(true)
            .build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build()

        return try {
            val result = credentialManager.getCredential(activity, request)
            val credential = result.credential
            if (credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                val googleId = GoogleIdTokenCredential.createFrom(credential.data)
                val authResult = Firebase.auth
                    .signInWithCredential(GoogleAuthProvider.getCredential(googleId.idToken, null))
                    .await()
                authResult.user
            } else {
                null
            }
        } catch (_: NoCredentialException) {
            null
        } catch (_: GetCredentialCancellationException) {
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Auto sign-in skipped: ${e.message}")
            null
        }
    }

    /**
     * Interactive 1-tap "Entrar com Google" flow using GetSignInWithGoogleOption.
     * Lets the user choose any Google account on the device and authorizes Firebase Auth.
     */
    suspend fun signInWithGoogleInteractive(context: Context): GoogleSignInOutcome {
        val activity = context.findHostActivity()
            ?: return GoogleSignInOutcome.Error("Não foi possível iniciar o login nesta tela. Tente novamente.")
        if (!isFirebaseConfigured(context)) {
            return GoogleSignInOutcome.Error(
                "Este APK foi compilado sem o google-services.json do Firebase. Adicione o Secret GOOGLE_SERVICES_JSON no GitHub Actions e gere um novo APK."
            )
        }
        val webClientId = runCatching { context.getString(R.string.default_web_client_id) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: return GoogleSignInOutcome.Error(
                "Configuração Google do Firebase ausente (default_web_client_id). Adicione o Secret GOOGLE_SERVICES_JSON no GitHub Actions."
            )

        val credentialManager = CredentialManager.create(activity)
        val signInOption = GetSignInWithGoogleOption.Builder(webClientId).build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(signInOption)
            .build()

        return try {
            val result = credentialManager.getCredential(activity, request)
            val credential = result.credential
            if (credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                val googleId = GoogleIdTokenCredential.createFrom(credential.data)
                val authResult = Firebase.auth
                    .signInWithCredential(GoogleAuthProvider.getCredential(googleId.idToken, null))
                    .await()
                val user = authResult.user
                if (user != null) {
                    GoogleSignInOutcome.Success(user)
                } else {
                    GoogleSignInOutcome.Error("Conta Google validada, mas a sessão não foi iniciada.")
                }
            } else {
                GoogleSignInOutcome.Error("Tipo de credencial Google não reconhecido.")
            }
        } catch (e: GetCredentialCancellationException) {
            Log.w(TAG, "Usuário cancelou o login com Google", e)
            GoogleSignInOutcome.Cancelled
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Erro ao fazer login com Google via Credential Manager", e)
            GoogleSignInOutcome.Error(
                e.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Não foi possível entrar com sua conta Google. Verifique sua conexão e tente novamente."
            )
        }
    }

    /**
     * Safely signs out from Firebase Auth and clears Credential Manager state inside NonCancellable
     * so account switching always lets the user pick a different Google account cleanly.
     */
    suspend fun signOutSafely(context: Context, onBeforeSignOut: () -> Unit = {}) {
        withContext(NonCancellable) {
            runCatching { onBeforeSignOut() }
            runCatching {
                CredentialManager.create(context.applicationContext)
                    .clearCredentialState(ClearCredentialStateRequest())
            }
            Firebase.auth.signOut()
        }
    }
}
