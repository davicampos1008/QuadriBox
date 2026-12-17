package com.example.data.remote

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import com.example.BuildConfig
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
import java.security.MessageDigest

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

data class SigningDiagnostic(
    val actualSha1Hex: String?,
    val expectedSha1HexList: List<String>,
    val isMismatch: Boolean
) {
    val primaryExpectedSha1Hex: String
        get() = expectedSha1HexList.firstOrNull().orEmpty()

    fun formatColons(hex: String?): String {
        val clean = hex?.trim()?.uppercase().orEmpty()
        if (clean.length != 40) return clean.ifBlank { "desconhecida" }
        return clean.chunked(2).joinToString(":")
    }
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

    /**
     * Reads the running APK's own signing certificate SHA-1 and compares it against all
     * certificate_hash entries declared in google-services.json.
     */
    fun inspectSigningDiagnostic(context: Context): SigningDiagnostic {
        val expectedList = BuildConfig.EXPECTED_FIREBASE_SHA1
            .split(",")
            .map { it.trim().lowercase() }
            .filter { it.length == 40 }
        val actual = getApkSigningSha1Hex(context)?.lowercase()
        val mismatch = expectedList.isNotEmpty() && !actual.isNullOrBlank() && actual !in expectedList
        return SigningDiagnostic(
            actualSha1Hex = actual,
            expectedSha1HexList = expectedList,
            isMismatch = mismatch
        )
    }

    @Suppress("DEPRECATION")
    private fun getApkSigningSha1Hex(context: Context): String? {
        return runCatching {
            val pm = context.packageManager
            val certBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val signingInfo = info.signingInfo ?: return null
                val sigs = if (signingInfo.hasMultipleSigners()) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo.signingCertificateHistory
                }
                sigs?.firstOrNull()?.toByteArray()
            } else {
                val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
                info.signatures?.firstOrNull()?.toByteArray()
            }
            if (certBytes == null) return null
            MessageDigest.getInstance("SHA-1")
                .digest(certBytes)
                .joinToString("") { "%02x".format(it) }
        }.getOrNull()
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
     * Always attempts Credential Manager first so that registering the APK's SHA-1 in Firebase
     * Console takes effect immediately without requiring a new APK build.
     */
    suspend fun signInWithGoogleInteractive(context: Context): GoogleSignInOutcome {
        val activity = context.findHostActivity()
            ?: return GoogleSignInOutcome.Error("Não foi possível iniciar o login nesta tela. Tente novamente.")
        if (!isFirebaseConfigured(context)) {
            return GoogleSignInOutcome.Error(
                "Este APK foi compilado sem o google-services.json do Firebase. Adicione o Secret GOOGLE_SERVICES_JSON no GitHub Actions e gere um novo APK."
            )
        }
        val signingDiag = inspectSigningDiagnostic(context)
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
                GoogleSignInOutcome.Error("Tipo de credencial Google não reconhecido (${credential.type}).")
            }
        } catch (e: GetCredentialCancellationException) {
            val detail = e.message?.trim().orEmpty()
            Log.w(TAG, "Google Sign-In cancelled or dismissed: $detail", e)
            val lower = detail.lowercase()
            val looksLikeAuthConfigError = lower.contains("reauth") ||
                lower.contains("16") ||
                lower.contains("10:") ||
                lower.contains("284") ||
                lower.contains("developer") ||
                lower.contains("caller") ||
                lower.contains("authorized") ||
                lower.contains("failed") ||
                lower.contains("mismatch") ||
                lower.contains("config") ||
                lower.contains("one tap") ||
                lower.contains("error")
            val isPlainUserCancel = !signingDiag.isMismatch && (detail.isBlank() ||
                ((lower.contains("cancel") || lower.contains("dismiss")) && !looksLikeAuthConfigError))
            if (signingDiag.isMismatch) {
                GoogleSignInOutcome.Error(
                    "O Google recusou o login porque a assinatura (SHA-1) deste APK do GitHub ainda não está autorizada no Firebase.\n" +
                        "• SHA-1 deste APK: ${signingDiag.formatColons(signingDiag.actualSha1Hex)}\n" +
                        "• SHA-1 no Firebase: ${signingDiag.formatColons(signingDiag.primaryExpectedSha1Hex)}\n" +
                        "Solução mais rápida (sem baixar novo APK): adicione o SHA-1 deste APK no Console do Firebase (Configurações do projeto → App Android → Adicionar impressão digital) ou configure o Secret ANDROID_KEYSTORE_BASE64 no GitHub."
                )
            } else if (!isPlainUserCancel) {
                val sha1Text = signingDiag.formatColons(signingDiag.actualSha1Hex)
                GoogleSignInOutcome.Error(
                    "O Google Play Services recusou o login após escolher a conta ($detail). " +
                        "SHA-1 deste APK: $sha1Text."
                )
            } else {
                GoogleSignInOutcome.Cancelled
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Erro ao fazer login com Google via Credential Manager", e)
            if (signingDiag.isMismatch) {
                GoogleSignInOutcome.Error(
                    "O Google recusou o login porque o SHA-1 deste APK (${signingDiag.formatColons(signingDiag.actualSha1Hex)}) não bate com o do Firebase (${signingDiag.formatColons(signingDiag.primaryExpectedSha1Hex)})."
                )
            } else {
                val sha1Hint = signingDiag.actualSha1Hex?.let {
                    " (SHA-1: ${signingDiag.formatColons(it)})"
                }.orEmpty()
                GoogleSignInOutcome.Error(
                    (e.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: "Não foi possível entrar com sua conta Google. Verifique sua conexão e tente novamente.") + sha1Hint
                )
            }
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
