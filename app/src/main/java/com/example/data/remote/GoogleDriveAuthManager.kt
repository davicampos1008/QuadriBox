package com.example.data.remote

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest

/**
 * Utility for reading the installed APK's signing certificate fingerprint (SHA-256 / SHA-1)
 * so the GitHub update checker can verify signature compatibility across releases.
 * Note: Google Drive OAuth authorization was intentionally removed so users never hit
 * Google Cloud verification blocks (Error 403) — users simply open Drive to copy a folder link
 * or pick files via Android's built-in file picker.
 */
object GoogleDriveAuthManager {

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
