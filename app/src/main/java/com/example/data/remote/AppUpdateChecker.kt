package com.example.data.remote

import android.content.Context
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject

data class AppUpdateInfo(
    val repoSlug: String,
    val currentVersionCode: Int,
    val currentVersionName: String,
    val remoteVersionCode: Int,
    val remoteVersionName: String,
    val hasUpdate: Boolean,
    val releaseHtmlUrl: String,
    val remoteSha256: String?,
    val localSha256: String?,
    val signatureMatches: Boolean?,
    val releaseNotes: String
)

/**
 * Checks the configured GitHub repository's `latest-apk` release metadata (`version.json` / Release API)
 * to notify the user when a newer QuadriBox version is available on GitHub.
 * Opens the official GitHub Release page in the system browser (no in-app APK download/execution).
 */
object AppUpdateChecker {

    private val repoSlugPattern = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")

    fun resolveEffectiveRepo(savedRepo: String): String {
        val cleanSaved = sanitizeRepoSlug(savedRepo)
        if (cleanSaved.isNotBlank()) return cleanSaved
        return sanitizeRepoSlug(BuildConfig.GITHUB_REPO)
    }

    fun sanitizeRepoSlug(raw: String): String {
        val trimmed = raw.trim()
            .removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .removePrefix("github.com/")
            .trim('/')
            .substringBefore("/releases")
            .substringBefore("/actions")
            .trim('/')
        return if (repoSlugPattern.matches(trimmed)) trimmed else ""
    }

    suspend fun checkForUpdate(
        context: Context,
        repoSlugRaw: String
    ): Result<AppUpdateInfo> = withContext(Dispatchers.IO) {
        val repoSlug = sanitizeRepoSlug(repoSlugRaw)
        if (repoSlug.isBlank()) {
            return@withContext Result.failure(
                IllegalArgumentException("Informe o repositório do GitHub no formato usuario/repositorio (ex: meuusuario/QuadriBox).")
            )
        }

        val apiUrl = "https://api.github.com/repos/$repoSlug/releases/tags/latest-apk"
        if (!NetworkModule.isSafeHttpsUrl(apiUrl)) {
            return@withContext Result.failure(IllegalArgumentException("URL de repositório inválida."))
        }

        runCatching {
            val request = Request.Builder()
                .url(apiUrl)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "QuadriBox-Android/${BuildConfig.VERSION_NAME}")
                .build()

            val releaseJson = NetworkModule.okHttpClient.newCall(request).execute().use { resp ->
                if (resp.code == 404) {
                    throw IllegalStateException("Release 'latest-apk' ainda não encontrada em $repoSlug. Rode o workflow no GitHub primeiro.")
                }
                if (!resp.isSuccessful) {
                    throw IllegalStateException("GitHub retornou HTTP ${resp.code} ao verificar atualizações.")
                }
                val body = resp.body?.string().orEmpty()
                JSONObject(body)
            }

            val htmlUrl = releaseJson.optString("html_url")
                .takeIf { NetworkModule.isSafeHttpsUrl(it) }
                ?: "https://github.com/$repoSlug/releases/tag/latest-apk"
            val title = releaseJson.optString("name", "")
            val notes = releaseJson.optString("body", "")

            // Try to read exact version.json asset if uploaded by build-apk.yml
            var remoteCode: Int? = null
            var remoteName: String? = null
            var remoteSha256: String? = null

            val assets = releaseJson.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    if (asset.optString("name").equals("version.json", ignoreCase = true)) {
                        val downloadUrl = asset.optString("browser_download_url")
                        if (NetworkModule.isSafeHttpsUrl(downloadUrl)) {
                            runCatching {
                                val vReq = Request.Builder()
                                    .url(downloadUrl)
                                    .header("User-Agent", "QuadriBox-Android/${BuildConfig.VERSION_NAME}")
                                    .build()
                                NetworkModule.okHttpClient.newCall(vReq).execute().use { vResp ->
                                    if (vResp.isSuccessful) {
                                        val vJson = JSONObject(vResp.body?.string().orEmpty())
                                        remoteCode = vJson.optInt("versionCode", -1).takeIf { it > 0 }
                                        remoteName = vJson.optString("versionName").takeIf { it.isNotBlank() }
                                        remoteSha256 = vJson.optString("sha256").takeIf { it.length >= 20 }
                                    }
                                }
                            }
                        }
                        break
                    }
                }
            }

            // Fallback parsing from release title/notes if version.json wasn't present on an older build
            if (remoteCode == null) {
                val buildMatch = Regex("""(?:Build|versionCode[`\s:=]+)\s*(\d+)""", RegexOption.IGNORE_CASE)
                    .find("$title\n$notes")
                remoteCode = buildMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
            }
            if (remoteName.isNullOrBlank()) {
                val verMatch = Regex("""v(\d+\.\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
                    .find("$title\n$notes")
                remoteName = verMatch?.groupValues?.getOrNull(1) ?: "Nova"
            }
            if (remoteSha256.isNullOrBlank()) {
                val shaMatch = Regex("""([0-9A-F]{2}(?::[0-9A-F]{2}){31})""", RegexOption.IGNORE_CASE)
                    .find(notes)
                remoteSha256 = shaMatch?.groupValues?.getOrNull(1)?.uppercase()
            }

            val localSha256 = GoogleDriveAuthManager.getAppSigningFingerprint(context, "SHA-256")?.uppercase()
            val normalizedRemoteSha = remoteSha256?.uppercase()?.takeIf { it.contains(":") }
            val sigMatches = if (localSha256 != null && normalizedRemoteSha != null) {
                localSha256.equals(normalizedRemoteSha, ignoreCase = true)
            } else {
                null
            }

            val finalRemoteCode = remoteCode ?: 0
            AppUpdateInfo(
                repoSlug = repoSlug,
                currentVersionCode = BuildConfig.VERSION_CODE,
                currentVersionName = BuildConfig.VERSION_NAME,
                remoteVersionCode = finalRemoteCode,
                remoteVersionName = remoteName ?: "Nova",
                hasUpdate = finalRemoteCode > BuildConfig.VERSION_CODE,
                releaseHtmlUrl = htmlUrl,
                remoteSha256 = normalizedRemoteSha,
                localSha256 = localSha256,
                signatureMatches = sigMatches,
                releaseNotes = notes
            )
        }
    }
}
