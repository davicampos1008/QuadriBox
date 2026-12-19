package com.example.data.remote

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.Build
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.suspendCancellableCoroutine
import java.security.MessageDigest
import kotlin.coroutines.resume

/**
 * Handles in-app Google Drive OAuth2 authorization (via Google Play Services Identity AuthorizationClient)
 * so users can authorize Drive directly inside QuadriBox to browse "Meu Drive" and "Compartilhados comigo"
 * (folders & links shared by friends), plus reads the installed APK's signing fingerprint for update verification.
 */
object GoogleDriveAuthManager {

    private const val SCOPE_DRIVE_READONLY = "https://www.googleapis.com/auth/drive.readonly"

    /**
     * Attempts to obtain a fresh, non-expired Google Drive OAuth2 access token completely silently
     * (no UI prompt) if the user has already granted Drive permission on this Google account/device.
     * Returns null when interactive user consent is still required or Play Services is unavailable.
     */
    suspend fun tryGetDriveTokenSilently(context: Context): String? {
        return runCatching {
            val request = AuthorizationRequest.builder()
                .setRequestedScopes(listOf(Scope(SCOPE_DRIVE_READONLY)))
                .build()
            suspendCancellableCoroutine { cont ->
                Identity.getAuthorizationClient(context.applicationContext)
                    .authorize(request)
                    .addOnSuccessListener { result ->
                        if (cont.isActive) {
                            val token = if (!result.hasResolution()) {
                                result.accessToken?.takeIf { it.isNotBlank() }
                            } else {
                                null
                            }
                            cont.resume(token)
                        }
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume(null)
                    }
            }
        }.getOrNull()
    }

    fun requestDriveAuthorization(
        activity: Activity,
        onAccessToken: (accessToken: String) -> Unit,
        onNeedsUserConsent: (IntentSender) -> Unit,
        onError: (String) -> Unit
    ) {
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(SCOPE_DRIVE_READONLY)))
            .build()

        Identity.getAuthorizationClient(activity)
            .authorize(request)
            .addOnSuccessListener { result ->
                if (result.hasResolution()) {
                    val pendingIntent = result.pendingIntent
                    if (pendingIntent != null) {
                        onNeedsUserConsent(pendingIntent.intentSender)
                    } else {
                        onError("Não foi possível abrir a tela de permissão do Google Drive.")
                    }
                } else {
                    val token = result.accessToken
                    if (!token.isNullOrBlank()) {
                        onAccessToken(token)
                    } else {
                        onError("O Google não retornou o token de acesso do Drive. Tente novamente.")
                    }
                }
            }
            .addOnFailureListener { err ->
                val detail = err.localizedMessage?.takeIf { it.isNotBlank() } ?: "Erro ao conectar ao Google Drive."
                onError(detail)
            }
    }

    fun handleAuthorizationResult(
        activity: Activity,
        data: Intent?,
        onAccessToken: (accessToken: String) -> Unit,
        onError: (String) -> Unit
    ) {
        runCatching {
            val result = Identity.getAuthorizationClient(activity)
                .getAuthorizationResultFromIntent(data)
            val token = result.accessToken
            if (!token.isNullOrBlank()) {
                onAccessToken(token)
            } else {
                onError("Permissão do Google Drive não foi concluída.")
            }
        }.onFailure { err ->
            onError(err.localizedMessage?.takeIf { it.isNotBlank() } ?: "Permissão do Google Drive cancelada ou recusada.")
        }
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
