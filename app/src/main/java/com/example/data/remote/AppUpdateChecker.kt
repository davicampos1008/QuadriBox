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
    val directApkUrl: String? = null,
    val remoteSha256: String?,
    val localSha256: String?,
    val signatureMatches: Boolean?,
    val releaseNotes: String
)

/**
 * Checks the configured GitHub repository's release metadata (`version.json`, `tags/latest-apk`,
 * or `releases/latest`) so any phone or tablet can check and download updates in the browser
 * without needing a GitHub account when the repository is Public.
 * Opens the GitHub Release / APK URL in the system browser (no in-app APK download/execution).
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

    private val lightweightHttpClient: OkHttpClient by lazy {
        NetworkModule.okHttpClient.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .writeTimeout(4, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    private val cacheLock = Any()
    private var cachedRepoSlug: String = ""
    private var cachedEtag: String? = null
    private var cachedLastModified: String? = null
    private var cachedInfo: AppUpdateInfo? = null
    private var cachedLocalSha256: String? = null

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
        val url = "https://github.com/$clean/releases/latest"
        return url.takeIf { NetworkModule.isSafeHttpsUrl(it) }
    }

    fun buildDirectApkUrl(repoSlugRaw: String): String? {
        val clean = sanitizeRepoSlug(repoSlugRaw)
        if (clean.isBlank()) return null
        val url = "https://github.com/$clean/releases/download/latest-apk/QuadriBox-Android.apk"
        return url.takeIf { NetworkModule.isSafeHttpsUrl(it) }
    }

    /**
     * Ultra-lightweight, silent version probe designed for frequent background polling (e.g., every 5s).
     * - Queries ONLY the static GitHub Release CDN asset (`version.json`), avoiding GitHub REST API rate limits.
     * - Uses HTTP `If-None-Match` (ETag) / `If-Modified-Since` so unchanged checks return `304 Not Modified`
     *   with 0-byte payloads and zero JSON parsing.
     * - Never throws and never touches the main thread.
     */
    suspend fun checkVersionLightweight(
        context: Context,
        repoSlugRaw: String
    ): AppUpdateInfo? = withContext(Dispatchers.IO) {
        val repoSlug = sanitizeRepoSlug(repoSlugRaw)
        if (repoSlug.isBlank()) return@withContext null

        val directVersionUrl = "https://github.com/$repoSlug/releases/download/latest-apk/version.json"
        if (!NetworkModule.isSafeHttpsUrl(directVersionUrl)) return@withContext null

        val (prevEtag, prevLastMod, prevInfo, localSha) = synchronized(cacheLock) {
            if (cachedRepoSlug != repoSlug) {
                cachedRepoSlug = repoSlug
                cachedEtag = null
                cachedLastModified = null
                cachedInfo = null
            }
            if (cachedLocalSha256 == null) {
                cachedLocalSha256 = GoogleDriveAuthManager.getAppSigningFingerprint(context, "SHA-256")?.uppercase()
            }
            Quad(cachedEtag, cachedLastModified, cachedInfo, cachedLocalSha256)
        }

        runCatching {
            val reqBuilder = Request.Builder()
                .url(directVersionUrl)
                .header("Accept", "application/json")
                .header("Cache-Control", "no-cache")
                .header("User-Agent", "QuadriBox-Android/${BuildConfig.VERSION_NAME}")
            prevEtag?.let { reqBuilder.header("If-None-Match", it) }
            prevLastMod?.let { reqBuilder.header("If-Modified-Since", it) }

            lightweightHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code == 304) {
                    return@use prevInfo
                }
                if (!resp.isSuccessful) {
                    return@use prevInfo
                }
                val body = resp.body?.string().orEmpty().trim()
                if (!body.startsWith("{")) return@use prevInfo

                val vJson = JSONObject(body)
                val remoteCode = vJson.optInt("versionCode", -1).takeIf { it > 0 } ?: return@use prevInfo
                val remoteName = vJson.optString("versionName").takeIf { it.isNotBlank() } ?: "Nova"
                val remoteSha256 = vJson.optString("sha256").uppercase().takeIf { it.contains(":") && it.length >= 20 }
                val defaultApkUrl = "https://github.com/$repoSlug/releases/download/latest-apk/QuadriBox-Android.apk"
                val apkUrl = vJson.optString("apkUrl").takeIf { NetworkModule.isSafeHttpsUrl(it) } ?: defaultApkUrl
                val sigMatches = if (localSha != null && remoteSha256 != null) {
                    localSha.equals(remoteSha256, ignoreCase = true)
                } else {
                    null
                }

                val info = AppUpdateInfo(
                    repoSlug = repoSlug,
                    currentVersionCode = BuildConfig.VERSION_CODE,
                    currentVersionName = BuildConfig.VERSION_NAME,
                    remoteVersionCode = remoteCode,
                    remoteVersionName = remoteName,
                    hasUpdate = remoteCode > BuildConfig.VERSION_CODE,
                    releaseHtmlUrl = "https://github.com/$repoSlug/releases/tag/latest-apk",
                    directApkUrl = apkUrl,
                    remoteSha256 = remoteSha256,
                    localSha256 = localSha,
                    signatureMatches = sigMatches,
                    releaseNotes = ""
                )

                synchronized(cacheLock) {
                    if (cachedRepoSlug == repoSlug) {
                        resp.header("ETag")?.takeIf { it.isNotBlank() }?.let { cachedEtag = it }
                        resp.header("Last-Modified")?.takeIf { it.isNotBlank() }?.let { cachedLastModified = it }
                        cachedInfo = info
                    }
                }
                info
            }
        }.getOrDefault(prevInfo)
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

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
        val defaultDirectApkUrl = "https://github.com/$repoSlug/releases/download/latest-apk/QuadriBox-Android.apk"
        val directVersionUrl = "https://github.com/$repoSlug/releases/download/latest-apk/version.json"
        val apiTagUrl = "https://api.github.com/repos/$repoSlug/releases/tags/latest-apk"
        val apiLatestUrl = "https://api.github.com/repos/$repoSlug/releases/latest"
        if (!NetworkModule.isSafeHttpsUrl(directVersionUrl) || !NetworkModule.isSafeHttpsUrl(apiTagUrl)) {
            return@withContext Result.failure(IllegalArgumentException("URL de repositório inválida."))
        }

        runCatching {
            var htmlUrl = fallbackHtmlUrl
            var directApkUrl: String? = null
            var title = ""
            var notes = ""
            var remoteCode: Int? = null
            var remoteName: String? = null
            var remoteSha256: String? = null

            // Strategy 1: Fast CDN fetch directly from github.com release asset (zero API rate limit, no GitHub login needed on public repos)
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
                            val parsedApkUrl = vJson.optString("apkUrl").takeIf { NetworkModule.isSafeHttpsUrl(it) }
                            directApkUrl = parsedApkUrl ?: defaultDirectApkUrl
                        }
                    }
                }
            } catch (t: Throwable) {
                lastNetworkError = t
            }

            // Strategy 2 & 3: Fallback to GitHub Releases REST API (`tags/latest-apk`, then `releases/latest`)
            if (remoteCode == null) {
                try {
                    val releaseJson = fetchReleaseJson(apiTagUrl)
                        ?: fetchReleaseJson(apiLatestUrl)
                        ?: throw IllegalStateException(
                            "O repositório $repoSlug ainda está Privado no GitHub (ou sem release pública). " +
                                "Para atualizar em qualquer celular/tablet sem precisar de conta GitHub, mude o repositório para Público em Settings → Danger Zone → Change visibility → Public."
                        )

                    htmlUrl = releaseJson.optString("html_url")
                        .takeIf { NetworkModule.isSafeHttpsUrl(it) }
                        ?: fallbackHtmlUrl
                    title = releaseJson.optString("name", "")
                    notes = releaseJson.optString("body", "")

                    val assets = releaseJson.optJSONArray("assets")
                    if (assets != null) {
                        for (i in 0 until assets.length()) {
                            val asset = assets.optJSONObject(i) ?: continue
                            val assetName = asset.optString("name")
                            val downloadUrl = asset.optString("browser_download_url")
                            if (assetName.endsWith(".apk", ignoreCase = true) && NetworkModule.isSafeHttpsUrl(downloadUrl)) {
                                directApkUrl = downloadUrl
                            }
                            if (assetName.equals("version.json", ignoreCase = true) && NetworkModule.isSafeHttpsUrl(downloadUrl)) {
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
                        "O servidor do GitHub demorou para responder nesta rede. " +
                            "Toque em \"Abrir Releases no GitHub\" abaixo para acessar direto no navegador."
                    )
                } catch (e: UnknownHostException) {
                    throw IllegalStateException(
                        "Sem conexão com o GitHub no momento. Verifique sua internet ou tente novamente."
                    )
                } catch (e: IOException) {
                    val hint = if (directHttpStatus == 404) {
                        "O repositório $repoSlug ainda está Privado no GitHub. Deixe-o Público para atualizar em qualquer aparelho sem login. "
                    } else {
                        "Não foi possível conectar ao GitHub nesta rede (${e.localizedMessage ?: "tempo esgotado"}). "
                    }
                    throw IllegalStateException(
                        "${hint}Você também pode tocar em \"Abrir Releases no GitHub\" abaixo."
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
                directApkUrl = directApkUrl ?: defaultDirectApkUrl.takeIf { NetworkModule.isSafeHttpsUrl(it) },
                remoteSha256 = normalizedRemoteSha,
                localSha256 = localSha256,
                signatureMatches = sigMatches,
                releaseNotes = notes
            )
        }
    }

    private fun fetchReleaseJson(apiUrl: String): JSONObject? {
        val request = Request.Builder()
            .url(apiUrl)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "QuadriBox-Android/${BuildConfig.VERSION_NAME}")
            .build()
        return updateHttpClient.newCall(request).execute().use { resp ->
            when {
                resp.code == 404 || resp.code == 401 || resp.code == 403 -> null
                !resp.isSuccessful -> throw IllegalStateException(
                    "O GitHub retornou HTTP ${resp.code}. Toque em \"Abrir Releases no GitHub\" abaixo para verificar direto."
                )
                else -> JSONObject(resp.body?.string().orEmpty())
            }
        }
    }
}
