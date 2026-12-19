package com.example.data.remote

import android.content.Context
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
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

data class ReleaseCandidate(
    val versionCode: Int,
    val versionName: String,
    val publishedAtIso: String = "",
    val htmlUrl: String,
    val directApkUrl: String? = null,
    val remoteSha256: String? = null,
    val releaseNotes: String = "",
    val isPreRelease: Boolean = false
)

data class ApkAssetCandidate(
    val name: String,
    val downloadUrl: String,
    val updatedAtIso: String = ""
)

/**
 * Checks the configured GitHub repository's releases (`version.json`, `/releases`, `releases/latest`,
 * and `tags/latest-apk`) and ALWAYS selects the newest/highest available version across all
 * published releases and APK assets.
 * Opens the latest GitHub Release / APK URL in the system browser (no in-app APK download/execution).
 */
object AppUpdateChecker {

    private val repoSlugPattern = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
    private val semVerRegex = Regex("""(\d+(?:\.\d+)+)""")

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
    private var cachedVersionJsonEtag: String? = null
    private var cachedVersionJsonLastMod: String? = null
    private var cachedVersionJsonCandidate: ReleaseCandidate? = null
    private var cachedLatestApiEtag: String? = null
    private var cachedLatestApiCandidate: ReleaseCandidate? = null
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

    fun parseSemVerParts(raw: String): List<Int> {
        val match = semVerRegex.find(raw) ?: return emptyList()
        return match.groupValues[1]
            .split('.')
            .mapNotNull { it.toIntOrNull() }
    }

    /**
     * Compares two semantic version strings (e.g., "v1.6.0" vs "1.5.2").
     * Returns > 0 if [a] is newer than [b], < 0 if older, 0 if equal or incomparable.
     */
    fun compareSemVer(a: String, b: String): Int {
        val pa = parseSemVerParts(a)
        val pb = parseSemVerParts(b)
        if (pa.isEmpty() || pb.isEmpty()) return 0
        val maxLen = maxOf(pa.size, pb.size)
        for (i in 0 until maxLen) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    /**
     * Selects the single newest/highest [ReleaseCandidate] among multiple available releases.
     */
    fun pickLatestReleaseCandidate(candidates: List<ReleaseCandidate>): ReleaseCandidate? {
        if (candidates.isEmpty()) return null
        return candidates.maxWithOrNull { a, b -> compareReleaseCandidates(a, b) }
    }

    internal fun compareReleaseCandidates(a: ReleaseCandidate, b: ReleaseCandidate): Int {
        val semCmp = compareSemVer(a.versionName, b.versionName)
        if (semCmp != 0) return semCmp

        if (a.versionCode > 0 || b.versionCode > 0) {
            val codeCmp = a.versionCode.compareTo(b.versionCode)
            if (codeCmp != 0) return codeCmp
        }

        val dateCmp = a.publishedAtIso.compareTo(b.publishedAtIso)
        if (dateCmp != 0) return dateCmp

        val stableCmp = (!a.isPreRelease).compareTo(!b.isPreRelease)
        if (stableCmp != 0) return stableCmp

        return (!a.directApkUrl.isNullOrBlank()).compareTo(!b.directApkUrl.isNullOrBlank())
    }

    /**
     * Selects the best & newest `.apk` asset when a release contains multiple `.apk` options
     * (prefers release/universal builds over debug builds, highest embedded version, newest timestamp).
     */
    fun pickBestApkAssetUrl(assets: List<ApkAssetCandidate>): String? {
        val valid = assets.filter {
            it.name.endsWith(".apk", ignoreCase = true) && NetworkModule.isSafeHttpsUrl(it.downloadUrl)
        }
        if (valid.isEmpty()) return null

        val best = valid.maxWithOrNull { a, b ->
            val aNonDebug = !a.name.contains("debug", ignoreCase = true)
            val bNonDebug = !b.name.contains("debug", ignoreCase = true)
            val debugCmp = aNonDebug.compareTo(bNonDebug)
            if (debugCmp != 0) return@maxWithOrNull debugCmp

            val semCmp = compareSemVer(a.name, b.name)
            if (semCmp != 0) return@maxWithOrNull semCmp

            val aUniversal = a.name.contains("universal", ignoreCase = true) ||
                a.name.equals("QuadriBox-Android.apk", ignoreCase = true)
            val bUniversal = b.name.contains("universal", ignoreCase = true) ||
                b.name.equals("QuadriBox-Android.apk", ignoreCase = true)
            val uniCmp = aUniversal.compareTo(bUniversal)
            if (uniCmp != 0) return@maxWithOrNull uniCmp

            a.updatedAtIso.compareTo(b.updatedAtIso)
        }
        return best?.downloadUrl
    }

    fun isCandidateNewerThanInstalled(
        candidate: ReleaseCandidate,
        installedVersionCode: Int,
        installedVersionName: String
    ): Boolean {
        if (candidate.versionCode > installedVersionCode) return true
        if (candidate.versionCode == 0 && compareSemVer(candidate.versionName, installedVersionName) > 0) return true
        return false
    }

    /**
     * Ultra-lightweight, silent version probe designed for frequent background polling (e.g., every 5s).
     * - Checks BOTH the static `latest-apk/version.json` CDN asset AND `releases/latest` using
     *   HTTP `If-None-Match` (ETag) so unchanged checks return `304 Not Modified` (0 bytes, zero API quota cost)
     *   and ALWAYS surfaces whichever release is strictly newest.
     */
    suspend fun checkVersionLightweight(
        context: Context,
        repoSlugRaw: String
    ): AppUpdateInfo? = withContext(Dispatchers.IO) {
        val repoSlug = sanitizeRepoSlug(repoSlugRaw)
        if (repoSlug.isBlank()) return@withContext null

        val directVersionUrl = "https://github.com/$repoSlug/releases/download/latest-apk/version.json"
        val latestApiUrl = "https://api.github.com/repos/$repoSlug/releases/latest"
        if (!NetworkModule.isSafeHttpsUrl(directVersionUrl) || !NetworkModule.isSafeHttpsUrl(latestApiUrl)) {
            return@withContext null
        }

        val stateSnapshot = synchronized(cacheLock) {
            if (cachedRepoSlug != repoSlug) {
                cachedRepoSlug = repoSlug
                cachedVersionJsonEtag = null
                cachedVersionJsonLastMod = null
                cachedVersionJsonCandidate = null
                cachedLatestApiEtag = null
                cachedLatestApiCandidate = null
                cachedInfo = null
            }
            if (cachedLocalSha256 == null) {
                cachedLocalSha256 = GoogleDriveAuthManager.getAppSigningFingerprint(context, "SHA-256")?.uppercase()
            }
            LightweightCacheSnapshot(
                versionJsonEtag = cachedVersionJsonEtag,
                versionJsonLastMod = cachedVersionJsonLastMod,
                versionJsonCandidate = cachedVersionJsonCandidate,
                latestApiEtag = cachedLatestApiEtag,
                latestApiCandidate = cachedLatestApiCandidate,
                prevInfo = cachedInfo,
                localSha = cachedLocalSha256
            )
        }

        runCatching {
            var newJsonCandidate = stateSnapshot.versionJsonCandidate
            var newJsonEtag = stateSnapshot.versionJsonEtag
            var newJsonLastMod = stateSnapshot.versionJsonLastMod
            var changed = false

            // 1. Probe static latest-apk/version.json CDN asset
            runCatching {
                val reqBuilder = Request.Builder()
                    .url(directVersionUrl)
                    .header("Accept", "application/json")
                    .header("Cache-Control", "no-cache")
                    .header("User-Agent", "QuadriBox-Android/${BuildConfig.VERSION_NAME}")
                stateSnapshot.versionJsonEtag?.let { reqBuilder.header("If-None-Match", it) }
                stateSnapshot.versionJsonLastMod?.let { reqBuilder.header("If-Modified-Since", it) }

                lightweightHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty().trim()
                        parseVersionJsonCandidate(body, repoSlug)?.let { parsed ->
                            newJsonCandidate = parsed
                            resp.header("ETag")?.takeIf { it.isNotBlank() }?.let { newJsonEtag = it }
                            resp.header("Last-Modified")?.takeIf { it.isNotBlank() }?.let { newJsonLastMod = it }
                            changed = true
                        }
                    }
                }
            }

            // 2. Probe /releases/latest with ETag so any newer versioned release tag is detected too
            var newApiCandidate = stateSnapshot.latestApiCandidate
            var newApiEtag = stateSnapshot.latestApiEtag
            runCatching {
                val apiReqBuilder = Request.Builder()
                    .url(latestApiUrl)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "QuadriBox-Android/${BuildConfig.VERSION_NAME}")
                stateSnapshot.latestApiEtag?.let { apiReqBuilder.header("If-None-Match", it) }

                lightweightHttpClient.newCall(apiReqBuilder.build()).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty().trim()
                        if (body.startsWith("{")) {
                            newApiCandidate = parseReleaseJsonCandidate(JSONObject(body), repoSlug, fetchVersionJsonAsset = true, client = lightweightHttpClient)
                            resp.header("ETag")?.takeIf { it.isNotBlank() }?.let { newApiEtag = it }
                            changed = true
                        }
                    }
                }
            }

            val best = pickLatestReleaseCandidate(listOfNotNull(newJsonCandidate, newApiCandidate))
                ?: return@runCatching stateSnapshot.prevInfo

            if (!changed && stateSnapshot.prevInfo != null) {
                return@runCatching stateSnapshot.prevInfo
            }

            val info = buildAppUpdateInfo(repoSlug, best, stateSnapshot.localSha)
            synchronized(cacheLock) {
                if (cachedRepoSlug == repoSlug) {
                    cachedVersionJsonEtag = newJsonEtag
                    cachedVersionJsonLastMod = newJsonLastMod
                    cachedVersionJsonCandidate = newJsonCandidate
                    cachedLatestApiEtag = newApiEtag
                    cachedLatestApiCandidate = newApiCandidate
                    cachedInfo = info
                }
            }
            info
        }.getOrDefault(stateSnapshot.prevInfo)
    }

    private data class LightweightCacheSnapshot(
        val versionJsonEtag: String?,
        val versionJsonLastMod: String?,
        val versionJsonCandidate: ReleaseCandidate?,
        val latestApiEtag: String?,
        val latestApiCandidate: ReleaseCandidate?,
        val prevInfo: AppUpdateInfo?,
        val localSha: String?
    )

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

        val directVersionUrl = "https://github.com/$repoSlug/releases/download/latest-apk/version.json"
        val apiReleasesListUrl = "https://api.github.com/repos/$repoSlug/releases?per_page=15"
        val apiTagUrl = "https://api.github.com/repos/$repoSlug/releases/tags/latest-apk"
        val apiLatestUrl = "https://api.github.com/repos/$repoSlug/releases/latest"
        if (!NetworkModule.isSafeHttpsUrl(directVersionUrl) || !NetworkModule.isSafeHttpsUrl(apiReleasesListUrl)) {
            return@withContext Result.failure(IllegalArgumentException("URL de repositório inválida."))
        }

        runCatching {
            val candidates = mutableListOf<ReleaseCandidate>()
            var directHttpStatus: Int? = null
            var lastNetworkError: Throwable? = null

            // Source 1: Fast static CDN check (`latest-apk/version.json`)
            try {
                val directReq = Request.Builder()
                    .url(directVersionUrl)
                    .header("Accept", "application/json")
                    .header("Cache-Control", "no-cache")
                    .header("User-Agent", "QuadriBox-Android/${BuildConfig.VERSION_NAME}")
                    .build()
                updateHttpClient.newCall(directReq).execute().use { resp ->
                    directHttpStatus = resp.code
                    if (resp.isSuccessful) {
                        parseVersionJsonCandidate(resp.body?.string().orEmpty(), repoSlug)?.let {
                            candidates.add(it)
                        }
                    }
                }
            } catch (t: Throwable) {
                lastNetworkError = t
            }

            // Source 2: All published GitHub Releases (`releases?per_page=15`) so even when multiple
            // releases/versions exist, we evaluate them all and ALWAYS pick the absolute latest!
            var fetchedAnyApiRelease = false
            try {
                val listJsonArray = fetchReleaseJsonArray(apiReleasesListUrl)
                if (listJsonArray != null && listJsonArray.length() > 0) {
                    fetchedAnyApiRelease = true
                    val maxToInspect = minOf(listJsonArray.length(), 15)
                    var assetProbeBudget = 2
                    for (i in 0 until maxToInspect) {
                        val relObj = listJsonArray.optJSONObject(i) ?: continue
                        if (relObj.optBoolean("draft", false)) continue
                        val candidate = parseReleaseJsonCandidate(
                            releaseJson = relObj,
                            repoSlug = repoSlug,
                            fetchVersionJsonAsset = assetProbeBudget > 0,
                            client = updateHttpClient
                        )
                        if (assetProbeBudget > 0) assetProbeBudget--
                        candidates.add(candidate)
                    }
                }
            } catch (t: Throwable) {
                lastNetworkError = t
            }

            // Source 3: Fallback to `/releases/latest` and `/releases/tags/latest-apk` if `/releases` list returned empty/blocked
            if (!fetchedAnyApiRelease) {
                try {
                    fetchReleaseJson(apiLatestUrl)?.let { rel ->
                        candidates.add(parseReleaseJsonCandidate(rel, repoSlug, fetchVersionJsonAsset = true, client = updateHttpClient))
                        fetchedAnyApiRelease = true
                    }
                    fetchReleaseJson(apiTagUrl)?.let { rel ->
                        candidates.add(parseReleaseJsonCandidate(rel, repoSlug, fetchVersionJsonAsset = true, client = updateHttpClient))
                        fetchedAnyApiRelease = true
                    }
                } catch (e: IllegalStateException) {
                    if (candidates.isEmpty()) throw e
                } catch (e: SocketTimeoutException) {
                    if (candidates.isEmpty()) {
                        throw IllegalStateException(
                            "O servidor do GitHub demorou para responder nesta rede. " +
                                "Toque em \"Abrir Releases no GitHub\" abaixo para acessar direto no navegador."
                        )
                    }
                } catch (e: UnknownHostException) {
                    if (candidates.isEmpty()) {
                        throw IllegalStateException(
                            "Sem conexão com o GitHub no momento. Verifique sua internet ou tente novamente."
                        )
                    }
                } catch (e: IOException) {
                    if (candidates.isEmpty()) {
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
            }

            val bestCandidate = pickLatestReleaseCandidate(candidates) ?: run {
                if (lastNetworkError is UnknownHostException) {
                    throw IllegalStateException("Sem conexão com o GitHub no momento. Verifique sua internet ou tente novamente.")
                }
                throw IllegalStateException(
                    "O repositório $repoSlug ainda está Privado no GitHub (ou sem release pública). " +
                        "Para atualizar em qualquer celular/tablet sem precisar de conta GitHub, mude o repositório para Público em Settings → Danger Zone → Change visibility → Public."
                )
            }

            val localSha256 = GoogleDriveAuthManager.getAppSigningFingerprint(context, "SHA-256")?.uppercase()
            val info = buildAppUpdateInfo(repoSlug, bestCandidate, localSha256)
            synchronized(cacheLock) {
                cachedRepoSlug = repoSlug
                cachedLocalSha256 = localSha256
                cachedInfo = info
            }
            info
        }
    }

    private fun buildAppUpdateInfo(
        repoSlug: String,
        best: ReleaseCandidate,
        localSha256: String?
    ): AppUpdateInfo {
        val defaultDirectApkUrl = "https://github.com/$repoSlug/releases/download/latest-apk/QuadriBox-Android.apk"
        val normalizedRemoteSha = best.remoteSha256?.uppercase()?.takeIf { it.contains(":") && it.length >= 20 }
        val sigMatches = if (localSha256 != null && normalizedRemoteSha != null) {
            localSha256.equals(normalizedRemoteSha, ignoreCase = true)
        } else {
            null
        }
        return AppUpdateInfo(
            repoSlug = repoSlug,
            currentVersionCode = BuildConfig.VERSION_CODE,
            currentVersionName = BuildConfig.VERSION_NAME,
            remoteVersionCode = best.versionCode,
            remoteVersionName = best.versionName.ifBlank { "Última" },
            hasUpdate = isCandidateNewerThanInstalled(best, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME),
            releaseHtmlUrl = best.htmlUrl,
            directApkUrl = best.directApkUrl ?: defaultDirectApkUrl.takeIf { NetworkModule.isSafeHttpsUrl(it) },
            remoteSha256 = normalizedRemoteSha,
            localSha256 = localSha256,
            signatureMatches = sigMatches,
            releaseNotes = best.releaseNotes
        )
    }

    private fun parseVersionJsonCandidate(bodyRaw: String, repoSlug: String): ReleaseCandidate? {
        val body = bodyRaw.trim()
        if (!body.startsWith("{")) return null
        val vJson = JSONObject(body)
        val remoteCode = vJson.optInt("versionCode", -1).takeIf { it > 0 } ?: return null
        val remoteName = vJson.optString("versionName").takeIf { it.isNotBlank() } ?: "Última"
        val remoteSha256 = vJson.optString("sha256").uppercase().takeIf { it.contains(":") && it.length >= 20 }
        val publishedAt = vJson.optString("publishedAt").ifBlank { vJson.optString("updatedAt") }
        val defaultApkUrl = "https://github.com/$repoSlug/releases/download/latest-apk/QuadriBox-Android.apk"
        val apkUrl = vJson.optString("apkUrl").takeIf { NetworkModule.isSafeHttpsUrl(it) } ?: defaultApkUrl
        return ReleaseCandidate(
            versionCode = remoteCode,
            versionName = remoteName,
            publishedAtIso = publishedAt,
            htmlUrl = "https://github.com/$repoSlug/releases/tag/latest-apk",
            directApkUrl = apkUrl,
            remoteSha256 = remoteSha256,
            releaseNotes = ""
        )
    }

    private fun parseReleaseJsonCandidate(
        releaseJson: JSONObject,
        repoSlug: String,
        fetchVersionJsonAsset: Boolean,
        client: OkHttpClient
    ): ReleaseCandidate {
        val fallbackHtmlUrl = "https://github.com/$repoSlug/releases/latest"
        val htmlUrl = releaseJson.optString("html_url")
            .takeIf { NetworkModule.isSafeHttpsUrl(it) }
            ?: fallbackHtmlUrl
        val tagName = releaseJson.optString("tag_name", "")
        val title = releaseJson.optString("name", "")
        val notes = releaseJson.optString("body", "")
        val publishedAt = releaseJson.optString("published_at")
            .ifBlank { releaseJson.optString("created_at", "") }
        val isPreRelease = releaseJson.optBoolean("prerelease", false)

        var remoteCode: Int? = null
        var remoteName: String? = null
        var remoteSha256: String? = null
        val apkAssets = mutableListOf<ApkAssetCandidate>()

        val assets = releaseJson.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val assetName = asset.optString("name")
                val downloadUrl = asset.optString("browser_download_url")
                val updatedAt = asset.optString("updated_at", "")
                if (assetName.endsWith(".apk", ignoreCase = true) && NetworkModule.isSafeHttpsUrl(downloadUrl)) {
                    apkAssets.add(ApkAssetCandidate(assetName, downloadUrl, updatedAt))
                }
                if (fetchVersionJsonAsset &&
                    assetName.equals("version.json", ignoreCase = true) &&
                    NetworkModule.isSafeHttpsUrl(downloadUrl)
                ) {
                    runCatching {
                        val vReq = Request.Builder()
                            .url(downloadUrl)
                            .header("User-Agent", "QuadriBox-Android/${BuildConfig.VERSION_NAME}")
                            .build()
                        client.newCall(vReq).execute().use { vResp ->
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
                .find("$title\n$notes\n$tagName")
            remoteCode = buildMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        }
        if (remoteName.isNullOrBlank()) {
            val verMatch = Regex("""v?(\d+\.\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
                .find("$tagName\n$title\n$notes")
            remoteName = verMatch?.groupValues?.getOrNull(1) ?: tagName.ifBlank { "Última" }
        }
        if (remoteSha256.isNullOrBlank()) {
            val shaMatch = Regex("""([0-9A-F]{2}(?::[0-9A-F]{2}){31})""", RegexOption.IGNORE_CASE)
                .find(notes)
            remoteSha256 = shaMatch?.groupValues?.getOrNull(1)?.uppercase()
        }

        return ReleaseCandidate(
            versionCode = remoteCode ?: 0,
            versionName = remoteName ?: "Última",
            publishedAtIso = publishedAt,
            htmlUrl = htmlUrl,
            directApkUrl = pickBestApkAssetUrl(apkAssets),
            remoteSha256 = remoteSha256,
            releaseNotes = notes,
            isPreRelease = isPreRelease
        )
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

    private fun fetchReleaseJsonArray(apiUrl: String): JSONArray? {
        val request = Request.Builder()
            .url(apiUrl)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "QuadriBox-Android/${BuildConfig.VERSION_NAME}")
            .build()
        return updateHttpClient.newCall(request).execute().use { resp ->
            when {
                !resp.isSuccessful -> null
                else -> {
                    val body = resp.body?.string().orEmpty().trim()
                    if (body.startsWith("[")) JSONArray(body) else null
                }
            }
        }
    }
}
