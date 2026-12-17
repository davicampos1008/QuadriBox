package com.example.data.remote

import android.content.Context
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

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

    private val updateHttpClient: OkHttpClient by lazy {
        NetworkModule.okHttpClient.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .callTimeout(18, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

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

    fun buildDirectReleaseUrl(repoSlugRaw: String): String? {
        val clean = sanitizeRepoSlug(repoSlugRaw)
        if (clean.isBlank()) return null
        val url = "https://github.com/$clean/releases/tag/latest-apk"
        return url.takeIf { NetworkModule.isSafeHttpsUrl(it) }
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

        val fallbackHtmlUrl = "https://github.com/$repoSlug/releases/tag/latest-apk"
        val directVersionUrl = "https://github.com/$repoSlug/releases/download/latest-apk/version.json"
        val apiUrl = "https://api.github.com/repos/$repoSlug/releases/tags/latest-apk"
        if (!NetworkModule.isSafeHttpsUrl(directVersionUrl) || !NetworkModule.isSafeHttpsUrl(apiUrl)) {
            return@withContext Result.failure(IllegalArgumentException("URL de repositório inválida."))
        }

        runCatching {
            var htmlUrl = fallbackHtmlUrl
            var title = ""
            var notes = ""
            var remoteCode: Int? = null
            var remoteName: String? = null
            var remoteSha256: String? = null

            // Strategy 1: Fast CDN fetch directly from github.com release asset (avoids api.github.com timeouts & rate limits)
            var directHttpStatus: Int? = null
            var lastNetworkError: Throwable? = null
            try {
                val directReq = Request.Builder()
                    .url(directVersionUrl)
                    .header("Accept", "application/json")
                    .header("User-Agent", "QuadriBox-Android/${BuildConfig.VERSION_NAME}")
                    .build()
                updateHttpClient.newCall(directReq).execute().use { resp ->
                    directHttpStatus = resp.code
                    if (resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty().trim()
                        if (body.startsWith("{")) {
                            val vJson = JSONObject(body)
                            remoteCode = vJson.optInt("versionCode", -1).takeIf { it > 0 }
                            remoteName = vJson.optString("versionName").takeIf { it.isNotBlank() }
                            remoteSha256 = vJson.optString("sha256").takeIf { it.length >= 20 }
                        }
                    }
                }
            } catch (t: Throwable) {
                lastNetworkError = t
            }

            // Strategy 2: Fallback to GitHub Releases REST API if direct asset wasn't fetched
            if (remoteCode == null) {
                try {
                    val request = Request.Builder()
                        .url(apiUrl)
                        .header("Accept", "application/vnd.github+json")
                        .header("User-Agent", "QuadriBox-Android/${BuildConfig.VERSION_NAME}")
                        .build()

                    val releaseJson = updateHttpClient.newCall(request).execute().use { resp ->
                        if (resp.code == 404 || resp.code == 401 || resp.code == 403) {
                            throw IllegalStateException(
                                "O repositório $repoSlug parece ser Privado (ou ainda não tem a release 'latest-apk'). " +
                                    "Toque em \"Abrir Releases no GitHub\" abaixo para acessar usando sua conta logada no celular."
                            )
                        }
                        if (!resp.isSuccessful) {
                            throw IllegalStateException(
                                "O GitHub retornou HTTP ${resp.code}. Toque em \"Abrir Releases no GitHub\" abaixo para verificar direto."
                            )
                        }
                        JSONObject(resp.body?.string().orEmpty())
                    }

                    htmlUrl = releaseJson.optString("html_url")
                        .takeIf { NetworkModule.isSafeHttpsUrl(it) }
                        ?: fallbackHtmlUrl
                    title = releaseJson.optString("name", "")
                    notes = releaseJson.optString("body", "")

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
                                        updateHttpClient.newCall(vReq).execute().use { vResp ->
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
                } catch (e: IllegalStateException) {
                    throw e
                } catch (e: SocketTimeoutException) {
                    throw IllegalStateException(
                        "O servidor do GitHub demorou para responder nesta rede Wi-Fi/dados. " +
                            "Use o botão \"Abrir Releases no GitHub\" abaixo para abrir direto no navegador ou app do GitHub."
                    )
                } catch (e: UnknownHostException) {
                    throw IllegalStateException(
                        "Sem conexão com o GitHub no momento. Verifique sua internet ou abra Releases direto no botão abaixo."
                    )
                } catch (e: IOException) {
                    val hint = if (directHttpStatus == 404) {
                        "O repositório $repoSlug parece ser Privado. "
                    } else {
                        "Não foi possível conectar à API do GitHub nesta rede (${e.localizedMessage ?: "tempo esgotado"}). "
                    }
                    throw IllegalStateException(
                        "${hint}Toque em \"Abrir Releases no GitHub\" abaixo para abrir direto na sua conta."
                    )
                }
            }

            if (remoteCode == null && lastNetworkError != null) {
                throw IllegalStateException(
                    "Não foi possível consultar a versão automaticamente. Use o botão \"Abrir Releases no GitHub\" abaixo."
                )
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
