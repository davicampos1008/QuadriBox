package com.example.data.remote

import android.accounts.Account
import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.activity.result.IntentSenderRequest
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.AccountPicker
import com.google.android.gms.common.api.Scope

/**
 * Handles native in-app Google Drive OAuth2 authorization for one or multiple Google accounts
 * using Play Services Identity AuthorizationClient (zero hardcoded secrets, user-controlled consent).
 */
object GoogleDriveAuthManager {

    val DRIVE_SCOPES: List<Scope> = listOf(
        Scope("https://www.googleapis.com/auth/drive.readonly"),
        Scope("https://www.googleapis.com/auth/drive.file")
    )

    /**
     * Builds Android's native Google Account picker intent so the user can select any existing
     * Google account on the device OR tap "+ Add account" to link a brand-new account.
     */
    fun createChooseGoogleAccountIntent(): Intent {
        val options = AccountPicker.AccountChooserOptions.Builder()
            .setAllowableAccountsTypes(listOf("com.google"))
            .setAlwaysShowAccountPicker(true)
            .build()
        return AccountPicker.newChooseAccountIntent(options)
    }

    /**
     * Requests Google Drive OAuth2 authorization (silently if already granted, or via interactive
     * Google consent sheet if needed). Passing [accountEmail] lets users authorize multiple accounts.
     */
    fun authorizeDriveAccount(
        context: Context,
        accountEmail: String? = null,
        onAuthorized: (accessToken: String, email: String?) -> Unit,
        onNeedsConsent: (intentSenderRequest: IntentSenderRequest, email: String?) -> Unit,
        onError: (message: String) -> Unit
    ) {
        val builder = AuthorizationRequest.builder()
            .setRequestedScopes(DRIVE_SCOPES)

        val cleanEmail = accountEmail?.trim()?.takeIf { it.contains("@") }
        if (cleanEmail != null) {
            builder.setAccount(Account(cleanEmail, "com.google"))
        }

        val request = builder.build()
        val client = Identity.getAuthorizationClient(context)
        client.authorize(request)
            .addOnSuccessListener { result: AuthorizationResult ->
                if (result.hasResolution()) {
                    val pendingIntent = result.pendingIntent
                    if (pendingIntent != null) {
                        val senderReq = IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                        onNeedsConsent(senderReq, cleanEmail)
                    } else {
                        onError("Não foi possível abrir a tela de permissão do Google Drive.")
                    }
                } else {
                    val token = result.accessToken
                    if (!token.isNullOrBlank()) {
                        onAuthorized(token, cleanEmail)
                    } else {
                        onError("O Google não retornou o token de acesso do Drive. Tente novamente.")
                    }
                }
            }
            .addOnFailureListener { exc ->
                onError(
                    exc.localizedMessage
                        ?: "Falha ao autorizar o Google Drive. Verifique se o Google Play Services está ativo."
                )
            }
    }

    /**
     * Extracts the OAuth2 access token after the user accepts the interactive Google Drive consent UI.
     */
    fun handleConsentResult(
        activity: Activity,
        resultCode: Int,
        data: Intent?,
        pendingEmail: String?,
        onAuthorized: (accessToken: String, email: String?) -> Unit,
        onError: (message: String) -> Unit
    ) {
        if (resultCode != Activity.RESULT_OK || data == null) {
            onError("Autorização do Google Drive cancelada pelo usuário.")
            return
        }
        try {
            val result = Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data)
            val token = result.accessToken
            if (!token.isNullOrBlank()) {
                onAuthorized(token, pendingEmail)
            } else {
                onError("Autorização concluída sem token de acesso. Tente novamente.")
            }
        } catch (t: Throwable) {
            onError(t.localizedMessage ?: "Erro ao concluir autorização do Google Drive.")
        }
    }
}
