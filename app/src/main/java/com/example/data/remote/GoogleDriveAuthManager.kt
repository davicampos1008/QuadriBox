package com.example.data.remote

import android.accounts.Account
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.result.IntentSenderRequest
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.AccountPicker
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import java.security.MessageDigest

/**
 * Handles native in-app Google Drive OAuth2 authorization for one or multiple Google accounts
 * using Play Services Identity AuthorizationClient, with clear diagnostics and a guided browser
 * OAuth fallback whenever an APK built externally (e.g. GitHub Actions) has an unregistered SHA-1.
 */
object GoogleDriveAuthManager {

    // Least-privilege read-only scope: never requests write/delete permissions on the user's Google Drive
    val DRIVE_SCOPES: List<Scope> = listOf(
        Scope("https://www.googleapis.com/auth/drive.readonly")
    )

    /**
     * Official Google OAuth 2.0 Playground URL pre-loaded with Google Drive read/write scopes.
     * Lets users authorize ANY number of Google accounts in their browser without needing an
     * Android SHA-1 OAuth client registered for custom-built GitHub APKs.
     */
    const val OAUTH_PLAYGROUND_DRIVE_URL: String =
        "https://developers.google.com/oauthplayground/" +
            "#step1&scopes=https%3A%2F%2Fwww.googleapis.com%2Fauth%2Fdrive.readonly%2C" +
            "https%3A%2F%2Fwww.googleapis.com%2Fauth%2Fdrive.file" +
            "&url=https%3A%2F%2F&content_type=application%2Fjson&http_method=GET" +
            "&useDefaultOauthCred=checked&oauthEndpointSelect=Google" +
            "&oauthAuthEndpointValue=https%3A%2F%2Faccounts.google.com%2Fo%2Foauth2%2Fv2%2Fauth" +
            "&oauthTokenEndpointValue=https%3A%2F%2Foauth2.googleapis.com%2Ftoken" +
            "&includeCredentials=unchecked&accessTokenType=bearer&autoRefreshToken=unchecked" +
            "&accessType=offline&forceAprovalPrompt=checked&response_type=code"

    fun createChooseGoogleAccountIntent(): Intent {
        val options = AccountPicker.AccountChooserOptions.Builder()
            .setAllowableAccountsTypes(listOf("com.google"))
            .setAlwaysShowAccountPicker(true)
            .build()
        return AccountPicker.newChooseAccountIntent(options)
    }

    /**
     * Requests Google Drive OAuth2 authorization natively via Play Services.
     * Signals [onNeedsBrowserFallback] if Play Services rejects the APK signature / OAuth client
     * so the UI can immediately guide the user through the working browser OAuth flow.
     */
    fun authorizeDriveAccount(
        context: Context,
        accountEmail: String? = null,
        onAuthorized: (accessToken: String, email: String?) -> Unit,
        onNeedsConsent: (intentSenderRequest: IntentSenderRequest, email: String?) -> Unit,
        onNeedsBrowserFallback: (reason: String, email: String?) -> Unit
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
                        onNeedsBrowserFallback(
                            "O Google Play Services não abriu o consentimento neste APK. Use a autorização rápida pelo navegador abaixo.",
                            cleanEmail
                        )
                    }
                } else {
                    val token = result.accessToken
                    if (!token.isNullOrBlank()) {
                        onAuthorized(token, cleanEmail)
                    } else {
                        onNeedsBrowserFallback(
                            "O Google não retornou o token automaticamente. Use a autorização rápida pelo navegador abaixo.",
                            cleanEmail
                        )
                    }
                }
            }
            .addOnFailureListener { exc ->
                val detail = if (exc is ApiException) {
                    "Play Services recusou a assinatura deste APK (código ${exc.statusCode})."
                } else {
                    exc.localizedMessage ?: "Play Services não pôde autorizar diretamente."
                }
                onNeedsBrowserFallback(
                    "$detail Use a autorização rápida pelo Google no navegador abaixo — funciona com qualquer conta!",
                    cleanEmail
                )
            }
    }

    /**
     * Extracts the OAuth2 access token after the user interacts with Google Play Services consent UI.
     */
    fun handleConsentResult(
        activity: Activity,
        resultCode: Int,
        data: Intent?,
        pendingEmail: String?,
        onAuthorized: (accessToken: String, email: String?) -> Unit,
        onNeedsBrowserFallback: (reason: String, email: String?) -> Unit
    ) {
        if (data != null) {
            try {
                val result = Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data)
                val token = result.accessToken
                if (!token.isNullOrBlank()) {
                    onAuthorized(token, pendingEmail)
                    return
                }
            } catch (apiEx: ApiException) {
                onNeedsBrowserFallback(
                    "O Google bloqueou o acesso direto para esta conta (código ${apiEx.statusCode}). " +
                        "Sem precisar de verificação: toque em \"Abrir App do Google Drive\" (Compartilhar → QuadriBox) ou em \"Selecionar Arquivos\" abaixo — funciona com qualquer conta! " +
                        "Para liberar login direto nesta conta, adicione o e-mail em Usuários de Teste no Google Cloud.",
                    pendingEmail
                )
                return
            } catch (_: Throwable) {
                // Fall through to fallback guidance below
            }
        }

        if (resultCode != Activity.RESULT_OK) {
            onNeedsBrowserFallback(
                "Se apareceu \"Erro 403: access_denied (em fase de testes)\", adicione esse e-mail em Usuários de Teste no Google Cloud OU use \"Abrir App do Google Drive\" (Compartilhar → QuadriBox) / \"Selecionar Arquivos\", que funcionam com qualquer conta sem verificação do Google!",
                pendingEmail
            )
            return
        }

        onNeedsBrowserFallback(
            "Autorização não retornou token. Use \"Abrir App do Google Drive\" (Compartilhar → QuadriBox) ou \"Selecionar Arquivos\" abaixo — funciona com qualquer conta!",
            pendingEmail
        )
    }

    /**
     * Reads the current installed APK's signing certificate fingerprint (SHA-1 or SHA-256).
     */
    fun getAppSigningFingerprint(context: Context, algorithm: String = "SHA-256"): String? {
        return runCatching {
            val pm = context.packageManager
            val certBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val signingInfo = info.signingInfo
                val sig = if (signingInfo?.hasMultipleSigners() == true) {
                    signingInfo.apkContentsSigners.firstOrNull()
                } else {
                    signingInfo?.signingCertificateHistory?.firstOrNull()
                }
                sig?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
                @Suppress("DEPRECATION")
                info.signatures?.firstOrNull()?.toByteArray()
            }
            if (certBytes == null) return@runCatching null
            val digest = MessageDigest.getInstance(algorithm).digest(certBytes)
            digest.joinToString(":") { "%02X".format(it) }
        }.getOrNull()
    }
}
