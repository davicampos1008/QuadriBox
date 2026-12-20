package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.MessageDigest
import java.security.SecureRandom

private val Context.quadriBoxDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "quadribox_settings"
)

enum class ReaderTintMode(val labelPt: String) {
    ORIGINAL("Original"),
    SEPIA("Sépia"),
    NIGHT("Noturno");

    companion object {
        fun fromString(value: String?): ReaderTintMode =
            entries.firstOrNull { it.name == value } ?: ORIGINAL
    }
}

enum class LibraryViewMode(val labelPt: String) {
    GRID("Quadrados"),
    LIST("Lista");

    companion object {
        fun fromString(value: String?): LibraryViewMode =
            entries.firstOrNull { it.name == value } ?: GRID
    }
}

enum class ReaderOrientation(val labelPt: String) {
    AUTO("Automático"),
    PORTRAIT("Retrato"),
    LANDSCAPE("Paisagem");

    companion object {
        fun fromString(value: String?): ReaderOrientation =
            entries.firstOrNull { it.name == value } ?: AUTO
    }
}

enum class ReaderBackgroundTheme(val labelPt: String, val colorHex: Long) {
    OLED_BLACK("Preto OLED", 0xFF07080C),
    DARK_SLATE("Escuro", 0xFF161A24),
    WARM_PAPER("Papel", 0xFFF2EAD7),
    SOFT_GRAY("Cinza", 0xFFD9DCE2);

    companion object {
        fun fromString(value: String?): ReaderBackgroundTheme =
            entries.firstOrNull { it.name == value } ?: OLED_BLACK
    }
}

data class ReaderSettings(
    val defaultReadingMode: ReadingMode = ReadingMode.LTR,
    val pageFitMode: PageFitMode = PageFitMode.FIT_PAGE,
    val warmEyeFilter: Boolean = false,
    val tintMode: ReaderTintMode = ReaderTintMode.ORIGINAL,
    val readerBackgroundTheme: ReaderBackgroundTheme = ReaderBackgroundTheme.OLED_BLACK,
    val pagePaddingDp: Int = 0,
    val tapZonesEnabled: Boolean = true,
    val volumeKeyPageTurn: Boolean = false,
    val animatePageTurn: Boolean = true,
    val grayscaleMode: Boolean = false,
    val adultContentUnlocked: Boolean = false,
    val hasHiddenPassword: Boolean = false,
    val readerDimLevel: Float = 0f,
    val readerBrightness: Float = -1f, // -1f = system default, 0.05f..1f = custom override
    val splitDoublePages: Boolean = true,
    val showMiniProgressBar: Boolean = true,
    val orientationLock: ReaderOrientation = ReaderOrientation.AUTO,
    val darkTheme: Boolean = true,
    val keepScreenOn: Boolean = true,
    val saveDestination: SaveDestination = SaveDestination.ANDROID_LOCAL,
    val androidExportTreeUri: String? = null,
    val androidExportFolderLabel: String? = null,
    val driveRootFolderName: String = "QuadriBox",
    val customRepositories: List<ComicRepositorySource> = emptyList(),
    val homeShortcutPromptShown: Boolean = false,
    val connectedDriveAccounts: List<String> = emptyList(),
    val activeDriveAccountEmail: String? = null,
    val githubUpdateRepo: String = "",
    val libraryViewMode: LibraryViewMode = LibraryViewMode.GRID,
    val lastActiveTabRoute: String = "library",
    val lastLibraryFilter: String = "ALL",
    val lastLibrarySort: String = "RECENT",
    val lastLibraryGroupBySeries: Boolean = true,
    val lastLibraryFolderPath: List<String> = emptyList(),
    val lowBandwidthDownloadMode: Boolean = false
)

class ReaderPreferences(private val context: Context) {

    private object Keys {
        val DEFAULT_READING_MODE = stringPreferencesKey("default_reading_mode")
        val PAGE_FIT_MODE = stringPreferencesKey("page_fit_mode")
        val WARM_EYE_FILTER = booleanPreferencesKey("warm_eye_filter")
        val TINT_MODE = stringPreferencesKey("reader_tint_mode")
        val READER_BACKGROUND_THEME = stringPreferencesKey("reader_background_theme_v1")
        val PAGE_PADDING_DP = androidx.datastore.preferences.core.intPreferencesKey("reader_page_padding_dp_v1")
        val TAP_ZONES_ENABLED = booleanPreferencesKey("reader_tap_zones_enabled_v1")
        val VOLUME_KEY_PAGE_TURN = booleanPreferencesKey("reader_volume_key_turn_v1")
        val ANIMATE_PAGE_TURN = booleanPreferencesKey("reader_animate_page_turn_v1")
        val GRAYSCALE_MODE = booleanPreferencesKey("reader_grayscale_mode_v1")
        val ADULT_CONTENT_UNLOCKED = booleanPreferencesKey("adult_content_unlocked_v1")
        val READER_DIM_LEVEL = floatPreferencesKey("reader_dim_level")
        val READER_BRIGHTNESS = floatPreferencesKey("reader_brightness")
        val SPLIT_DOUBLE_PAGES = booleanPreferencesKey("split_double_pages")
        val SHOW_MINI_PROGRESS = booleanPreferencesKey("show_mini_progress")
        val ORIENTATION_LOCK = stringPreferencesKey("orientation_lock")
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val SAVE_DESTINATION = stringPreferencesKey("save_destination")
        val ANDROID_EXPORT_TREE_URI = stringPreferencesKey("android_export_tree_uri")
        val ANDROID_EXPORT_FOLDER_LABEL = stringPreferencesKey("android_export_folder_label")
        val DRIVE_ROOT_FOLDER_NAME = stringPreferencesKey("drive_root_folder_name")
        val CUSTOM_REPOSITORIES_SERIALIZED = stringPreferencesKey("custom_repositories_v1")
        val LAST_READ_COMIC_ID = longPreferencesKey("last_read_comic_id")
        val ONLINE_STREAM_PROGRESS = stringPreferencesKey("online_stream_progress_v1")
        val HOME_SHORTCUT_PROMPT_SHOWN = booleanPreferencesKey("home_shortcut_prompt_shown")
        val CONNECTED_DRIVE_ACCOUNTS = stringPreferencesKey("connected_drive_accounts_v1")
        val ACTIVE_DRIVE_ACCOUNT = stringPreferencesKey("active_drive_account_v1")
        val GITHUB_UPDATE_REPO = stringPreferencesKey("github_update_repo_v1")
        val LIBRARY_VIEW_MODE = stringPreferencesKey("library_view_mode_v1")
        val HIDDEN_FOLDER_PASSWORD_HASH = stringPreferencesKey("hidden_folder_password_hash_v1")
        val DISMISSED_DRIVE_FILE_IDS = stringPreferencesKey("dismissed_drive_file_ids_v1")
        val LAST_ACTIVE_TAB_ROUTE = stringPreferencesKey("last_active_tab_route_v1")
        val LAST_LIBRARY_FILTER = stringPreferencesKey("last_library_filter_v1")
        val LAST_LIBRARY_SORT = stringPreferencesKey("last_library_sort_v1")
        val LAST_LIBRARY_GROUP_BY_SERIES = booleanPreferencesKey("last_library_group_by_series_v1")
        val LAST_LIBRARY_FOLDER_PATH = stringPreferencesKey("last_library_folder_path_v1")
        val LOW_BANDWIDTH_DOWNLOAD_MODE = booleanPreferencesKey("low_bandwidth_download_mode_v1")
    }

    val settingsFlow: Flow<ReaderSettings> = context.quadriBoxDataStore.data.map { prefs ->
        val accounts = prefs[Keys.CONNECTED_DRIVE_ACCOUNTS]
            .orEmpty()
            .lines()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
        ReaderSettings(
            defaultReadingMode = ReadingMode.fromString(prefs[Keys.DEFAULT_READING_MODE]),
            pageFitMode = PageFitMode.fromString(prefs[Keys.PAGE_FIT_MODE]),
            warmEyeFilter = prefs[Keys.WARM_EYE_FILTER] ?: false,
            tintMode = ReaderTintMode.fromString(prefs[Keys.TINT_MODE]),
            readerBackgroundTheme = ReaderBackgroundTheme.fromString(prefs[Keys.READER_BACKGROUND_THEME]),
            pagePaddingDp = (prefs[Keys.PAGE_PADDING_DP] ?: 0).coerceIn(0, 24),
            tapZonesEnabled = prefs[Keys.TAP_ZONES_ENABLED] ?: true,
            volumeKeyPageTurn = prefs[Keys.VOLUME_KEY_PAGE_TURN] ?: false,
            animatePageTurn = prefs[Keys.ANIMATE_PAGE_TURN] ?: true,
            grayscaleMode = prefs[Keys.GRAYSCALE_MODE] ?: false,
            adultContentUnlocked = prefs[Keys.ADULT_CONTENT_UNLOCKED] ?: false,
            hasHiddenPassword = !prefs[Keys.HIDDEN_FOLDER_PASSWORD_HASH].isNullOrBlank(),
            readerDimLevel = prefs[Keys.READER_DIM_LEVEL] ?: 0f,
            readerBrightness = prefs[Keys.READER_BRIGHTNESS] ?: -1f,
            splitDoublePages = prefs[Keys.SPLIT_DOUBLE_PAGES] ?: true,
            showMiniProgressBar = prefs[Keys.SHOW_MINI_PROGRESS] ?: true,
            orientationLock = ReaderOrientation.fromString(prefs[Keys.ORIENTATION_LOCK]),
            darkTheme = prefs[Keys.DARK_THEME] ?: true,
            keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: true,
            saveDestination = SaveDestination.fromString(prefs[Keys.SAVE_DESTINATION]),
            androidExportTreeUri = prefs[Keys.ANDROID_EXPORT_TREE_URI],
            androidExportFolderLabel = prefs[Keys.ANDROID_EXPORT_FOLDER_LABEL],
            driveRootFolderName = prefs[Keys.DRIVE_ROOT_FOLDER_NAME]?.takeIf { it.isNotBlank() } ?: "QuadriBox",
            customRepositories = deserializeCustomRepos(prefs[Keys.CUSTOM_REPOSITORIES_SERIALIZED].orEmpty()),
            homeShortcutPromptShown = prefs[Keys.HOME_SHORTCUT_PROMPT_SHOWN] ?: false,
            connectedDriveAccounts = accounts,
            activeDriveAccountEmail = prefs[Keys.ACTIVE_DRIVE_ACCOUNT]?.takeIf { it.isNotBlank() }
                ?: accounts.firstOrNull(),
            githubUpdateRepo = prefs[Keys.GITHUB_UPDATE_REPO].orEmpty(),
            libraryViewMode = LibraryViewMode.fromString(prefs[Keys.LIBRARY_VIEW_MODE]),
            lastActiveTabRoute = prefs[Keys.LAST_ACTIVE_TAB_ROUTE]?.takeIf { it.isNotBlank() } ?: "library",
            lastLibraryFilter = prefs[Keys.LAST_LIBRARY_FILTER]?.takeIf { it.isNotBlank() } ?: "ALL",
            lastLibrarySort = prefs[Keys.LAST_LIBRARY_SORT]?.takeIf { it.isNotBlank() } ?: "RECENT",
            lastLibraryGroupBySeries = prefs[Keys.LAST_LIBRARY_GROUP_BY_SERIES] ?: true,
            lastLibraryFolderPath = deserializeFolderPath(prefs[Keys.LAST_LIBRARY_FOLDER_PATH].orEmpty()),
            lowBandwidthDownloadMode = prefs[Keys.LOW_BANDWIDTH_DOWNLOAD_MODE] ?: false
        )
    }

    suspend fun setDefaultReadingMode(mode: ReadingMode) {
        context.quadriBoxDataStore.edit { it[Keys.DEFAULT_READING_MODE] = mode.name }
    }

    suspend fun setPageFitMode(mode: PageFitMode) {
        context.quadriBoxDataStore.edit { it[Keys.PAGE_FIT_MODE] = mode.name }
    }

    suspend fun setWarmEyeFilter(enabled: Boolean) {
        context.quadriBoxDataStore.edit {
            it[Keys.WARM_EYE_FILTER] = enabled
            it[Keys.TINT_MODE] = if (enabled) ReaderTintMode.SEPIA.name else ReaderTintMode.ORIGINAL.name
        }
    }

    suspend fun setTintMode(mode: ReaderTintMode) {
        context.quadriBoxDataStore.edit {
            it[Keys.TINT_MODE] = mode.name
            it[Keys.WARM_EYE_FILTER] = mode == ReaderTintMode.SEPIA
        }
    }

    suspend fun setReaderBackgroundTheme(theme: ReaderBackgroundTheme) {
        context.quadriBoxDataStore.edit { it[Keys.READER_BACKGROUND_THEME] = theme.name }
    }

    suspend fun setPagePaddingDp(dp: Int) {
        context.quadriBoxDataStore.edit { it[Keys.PAGE_PADDING_DP] = dp.coerceIn(0, 24) }
    }

    suspend fun setTapZonesEnabled(enabled: Boolean) {
        context.quadriBoxDataStore.edit { it[Keys.TAP_ZONES_ENABLED] = enabled }
    }

    suspend fun setVolumeKeyPageTurn(enabled: Boolean) {
        context.quadriBoxDataStore.edit { it[Keys.VOLUME_KEY_PAGE_TURN] = enabled }
    }

    suspend fun setAnimatePageTurn(enabled: Boolean) {
        context.quadriBoxDataStore.edit { it[Keys.ANIMATE_PAGE_TURN] = enabled }
    }

    suspend fun setGrayscaleMode(enabled: Boolean) {
        context.quadriBoxDataStore.edit { it[Keys.GRAYSCALE_MODE] = enabled }
    }

    suspend fun setAdultContentUnlocked(unlocked: Boolean) {
        context.quadriBoxDataStore.edit { it[Keys.ADULT_CONTENT_UNLOCKED] = unlocked }
    }

    suspend fun setHiddenFolderPassword(rawPassword: String): String? {
        val clean = rawPassword.trim()
        if (clean.length < 4) return null
        val hashed = createSaltedPasswordHash(clean)
        context.quadriBoxDataStore.edit { it[Keys.HIDDEN_FOLDER_PASSWORD_HASH] = hashed }
        return hashed
    }

    suspend fun getHiddenFolderPasswordHash(): String? {
        return context.quadriBoxDataStore.data.first()[Keys.HIDDEN_FOLDER_PASSWORD_HASH]
            ?.trim()
            ?.takeIf { it.contains(':') && it.length in 16..200 }
    }

    suspend fun applySyncedHiddenFolderPasswordHash(remoteHash: String) {
        val clean = remoteHash.trim()
        if (!clean.contains(':') || clean.length !in 16..200) return
        context.quadriBoxDataStore.edit { prefs ->
            if (prefs[Keys.HIDDEN_FOLDER_PASSWORD_HASH] != clean) {
                prefs[Keys.HIDDEN_FOLDER_PASSWORD_HASH] = clean
            }
        }
    }

    suspend fun verifyHiddenFolderPassword(rawPassword: String): Boolean {
        val stored = context.quadriBoxDataStore.data.first()[Keys.HIDDEN_FOLDER_PASSWORD_HASH].orEmpty()
        return verifyPasswordHash(rawPassword, stored)
    }

    suspend fun clearHiddenFolderPassword() {
        context.quadriBoxDataStore.edit { it.remove(Keys.HIDDEN_FOLDER_PASSWORD_HASH) }
    }

    suspend fun getDismissedDriveFileIds(): Set<String> {
        val raw = context.quadriBoxDataStore.data.first()[Keys.DISMISSED_DRIVE_FILE_IDS].orEmpty()
        if (raw.isBlank()) return emptySet()
        return raw.lines().map { it.trim() }.filter { it.isNotBlank() }.toSet()
    }

    suspend fun addDismissedDriveFileIds(ids: Collection<String>) {
        val cleanNew = ids.map { it.trim() }.filter { it.isNotBlank() }
        if (cleanNew.isEmpty()) return
        context.quadriBoxDataStore.edit { prefs ->
            val current = prefs[Keys.DISMISSED_DRIVE_FILE_IDS]
                .orEmpty()
                .lines()
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .toMutableSet()
            current.addAll(cleanNew)
            prefs[Keys.DISMISSED_DRIVE_FILE_IDS] = current.toList().takeLast(5000).joinToString("\n")
        }
    }

    suspend fun removeDismissedDriveFileIds(ids: Collection<String>) {
        val toRemove = ids.map { it.trim() }.filter { it.isNotBlank() }.toSet()
        if (toRemove.isEmpty()) return
        context.quadriBoxDataStore.edit { prefs ->
            val current = prefs[Keys.DISMISSED_DRIVE_FILE_IDS]
                .orEmpty()
                .lines()
                .map { it.trim() }
                .filter { it.isNotBlank() && it !in toRemove }
            prefs[Keys.DISMISSED_DRIVE_FILE_IDS] = current.joinToString("\n")
        }
    }

    suspend fun setReaderDimLevel(level: Float) {
        context.quadriBoxDataStore.edit { it[Keys.READER_DIM_LEVEL] = level.coerceIn(0f, 0.6f) }
    }

    suspend fun setReaderBrightness(brightness: Float) {
        context.quadriBoxDataStore.edit { it[Keys.READER_BRIGHTNESS] = brightness }
    }

    suspend fun setSplitDoublePages(enabled: Boolean) {
        context.quadriBoxDataStore.edit { it[Keys.SPLIT_DOUBLE_PAGES] = enabled }
    }

    suspend fun setShowMiniProgressBar(enabled: Boolean) {
        context.quadriBoxDataStore.edit { it[Keys.SHOW_MINI_PROGRESS] = enabled }
    }

    suspend fun setOrientationLock(orientation: ReaderOrientation) {
        context.quadriBoxDataStore.edit { it[Keys.ORIENTATION_LOCK] = orientation.name }
    }

    suspend fun setDarkTheme(enabled: Boolean) {
        context.quadriBoxDataStore.edit { it[Keys.DARK_THEME] = enabled }
    }

    suspend fun setKeepScreenOn(enabled: Boolean) {
        context.quadriBoxDataStore.edit { it[Keys.KEEP_SCREEN_ON] = enabled }
    }

    suspend fun setSaveDestination(destination: SaveDestination) {
        context.quadriBoxDataStore.edit { it[Keys.SAVE_DESTINATION] = destination.name }
    }

    suspend fun setAndroidExportFolder(treeUri: String, label: String) {
        context.quadriBoxDataStore.edit {
            it[Keys.ANDROID_EXPORT_TREE_URI] = treeUri
            it[Keys.ANDROID_EXPORT_FOLDER_LABEL] = label
            it[Keys.SAVE_DESTINATION] = SaveDestination.ANDROID_SAF_FOLDER.name
        }
    }

    suspend fun setDriveRootFolderName(name: String) {
        val clean = name.trim().ifBlank { "QuadriBox" }
        context.quadriBoxDataStore.edit { it[Keys.DRIVE_ROOT_FOLDER_NAME] = clean }
    }

    suspend fun addCustomRepository(name: String, domain: String) {
        val cleanName = name.trim().replace("|", " ").replace("\n", " ")
        val cleanDomain = domain.trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .removePrefix("www.")
            .substringBefore('/')
            .lowercase()
        if (cleanName.isBlank() || cleanDomain.isBlank() || !cleanDomain.contains('.')) return

        context.quadriBoxDataStore.edit { prefs ->
            val current = deserializeCustomRepos(prefs[Keys.CUSTOM_REPOSITORIES_SERIALIZED].orEmpty())
                .filterNot { it.domain.equals(cleanDomain, ignoreCase = true) }
            val updated = current + ComicRepositorySource(
                id = "custom_${cleanDomain.hashCode()}",
                name = cleanName,
                domain = cleanDomain,
                baseUrl = "https://$cleanDomain/",
                category = "Meu Repertório",
                description = "Repertório personalizado adicionado por você.",
                isCustom = true
            )
            prefs[Keys.CUSTOM_REPOSITORIES_SERIALIZED] = serializeCustomRepos(updated)
        }
    }

    suspend fun removeCustomRepository(domain: String) {
        context.quadriBoxDataStore.edit { prefs ->
            val current = deserializeCustomRepos(prefs[Keys.CUSTOM_REPOSITORIES_SERIALIZED].orEmpty())
                .filterNot { it.domain.equals(domain, ignoreCase = true) }
            prefs[Keys.CUSTOM_REPOSITORIES_SERIALIZED] = serializeCustomRepos(current)
        }
    }

    suspend fun setLastReadComicId(comicId: Long) {
        context.quadriBoxDataStore.edit { it[Keys.LAST_READ_COMIC_ID] = comicId }
    }

    suspend fun clearOrReplaceLastReadComicIdIfMatches(hiddenIds: Set<Long>, fallbackNonHiddenId: Long?) {
        if (hiddenIds.isEmpty()) return
        context.quadriBoxDataStore.edit { prefs ->
            val current = prefs[Keys.LAST_READ_COMIC_ID]
            if (current != null && current in hiddenIds) {
                if (fallbackNonHiddenId != null && fallbackNonHiddenId > 0L) {
                    prefs[Keys.LAST_READ_COMIC_ID] = fallbackNonHiddenId
                } else {
                    prefs.remove(Keys.LAST_READ_COMIC_ID)
                }
            }
        }
    }

    suspend fun markHomeShortcutPromptShown() {
        context.quadriBoxDataStore.edit { it[Keys.HOME_SHORTCUT_PROMPT_SHOWN] = true }
    }

    suspend fun setGithubUpdateRepo(repoSlug: String) {
        val clean = repoSlug.trim()
            .removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .removePrefix("github.com/")
            .trim('/')
        context.quadriBoxDataStore.edit { it[Keys.GITHUB_UPDATE_REPO] = clean }
    }

    suspend fun setLibraryViewMode(mode: LibraryViewMode) {
        context.quadriBoxDataStore.edit { it[Keys.LIBRARY_VIEW_MODE] = mode.name }
    }

    suspend fun setLastActiveTabRoute(route: String) {
        val clean = route.trim().takeIf { it in setOf("library", "trails", "drive", "discover") } ?: return
        context.quadriBoxDataStore.edit { prefs ->
            if (prefs[Keys.LAST_ACTIVE_TAB_ROUTE] != clean) {
                prefs[Keys.LAST_ACTIVE_TAB_ROUTE] = clean
            }
        }
    }

    suspend fun setLastLibraryFilter(filterName: String) {
        val clean = filterName.trim().ifBlank { "ALL" }
        context.quadriBoxDataStore.edit { prefs ->
            if (prefs[Keys.LAST_LIBRARY_FILTER] != clean) {
                prefs[Keys.LAST_LIBRARY_FILTER] = clean
            }
        }
    }

    suspend fun setLastLibrarySort(sortName: String) {
        val clean = sortName.trim().ifBlank { "RECENT" }
        context.quadriBoxDataStore.edit { prefs ->
            if (prefs[Keys.LAST_LIBRARY_SORT] != clean) {
                prefs[Keys.LAST_LIBRARY_SORT] = clean
            }
        }
    }

    suspend fun setLastLibraryGroupBySeries(grouped: Boolean) {
        context.quadriBoxDataStore.edit { prefs ->
            if (prefs[Keys.LAST_LIBRARY_GROUP_BY_SERIES] != grouped) {
                prefs[Keys.LAST_LIBRARY_GROUP_BY_SERIES] = grouped
            }
        }
    }

    suspend fun setLastLibraryFolderPath(segments: List<String>) {
        val serialized = serializeFolderPath(segments)
        context.quadriBoxDataStore.edit { prefs ->
            if (prefs[Keys.LAST_LIBRARY_FOLDER_PATH].orEmpty() != serialized) {
                prefs[Keys.LAST_LIBRARY_FOLDER_PATH] = serialized
            }
        }
    }

    suspend fun setLowBandwidthDownloadMode(enabled: Boolean) {
        context.quadriBoxDataStore.edit { prefs ->
            if (prefs[Keys.LOW_BANDWIDTH_DOWNLOAD_MODE] != enabled) {
                prefs[Keys.LOW_BANDWIDTH_DOWNLOAD_MODE] = enabled
            }
        }
    }

    suspend fun addConnectedDriveAccount(email: String) {
        val clean = email.trim()
        if (clean.isBlank()) return
        context.quadriBoxDataStore.edit { prefs ->
            val current = prefs[Keys.CONNECTED_DRIVE_ACCOUNTS]
                .orEmpty()
                .lines()
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .toMutableList()
            if (current.none { it.equals(clean, ignoreCase = true) }) {
                current.add(clean)
            }
            prefs[Keys.CONNECTED_DRIVE_ACCOUNTS] = current.joinToString("\n")
            prefs[Keys.ACTIVE_DRIVE_ACCOUNT] = clean
        }
    }

    suspend fun setActiveDriveAccount(email: String?) {
        context.quadriBoxDataStore.edit { prefs ->
            prefs[Keys.ACTIVE_DRIVE_ACCOUNT] = email?.trim().orEmpty()
        }
    }

    suspend fun removeConnectedDriveAccount(email: String) {
        val clean = email.trim()
        context.quadriBoxDataStore.edit { prefs ->
            val updated = prefs[Keys.CONNECTED_DRIVE_ACCOUNTS]
                .orEmpty()
                .lines()
                .map { it.trim() }
                .filter { it.isNotBlank() && !it.equals(clean, ignoreCase = true) }
            prefs[Keys.CONNECTED_DRIVE_ACCOUNTS] = updated.joinToString("\n")
            if (prefs[Keys.ACTIVE_DRIVE_ACCOUNT].equals(clean, ignoreCase = true)) {
                prefs[Keys.ACTIVE_DRIVE_ACCOUNT] = updated.firstOrNull().orEmpty()
            }
        }
    }

    suspend fun saveOnlineStreamPage(streamKey: String, pageIndex: Int) {
        val cleanKey = streamKey.trim().replace("|", "_").replace("\n", "")
        if (cleanKey.isBlank()) return
        context.quadriBoxDataStore.edit { prefs ->
            val map = parseProgressMap(prefs[Keys.ONLINE_STREAM_PROGRESS].orEmpty()).toMutableMap()
            map[cleanKey] = pageIndex.coerceAtLeast(0)
            // Keep most recent 80 entries
            val trimmed = map.entries.toList().takeLast(80)
            prefs[Keys.ONLINE_STREAM_PROGRESS] = trimmed.joinToString("\n") { "${it.key}|${it.value}" }
        }
    }

    suspend fun getOnlineStreamPage(streamKey: String): Int {
        val cleanKey = streamKey.trim().replace("|", "_").replace("\n", "")
        if (cleanKey.isBlank()) return 0
        val raw = context.quadriBoxDataStore.data.first()[Keys.ONLINE_STREAM_PROGRESS].orEmpty()
        return parseProgressMap(raw)[cleanKey] ?: 0
    }

    private fun parseProgressMap(raw: String): Map<String, Int> {
        if (raw.isBlank()) return emptyMap()
        val result = LinkedHashMap<String, Int>()
        raw.lines().forEach { line ->
            val sep = line.lastIndexOf('|')
            if (sep > 0) {
                val key = line.substring(0, sep)
                val page = line.substring(sep + 1).toIntOrNull()
                if (page != null) result[key] = page.coerceAtLeast(0)
            }
        }
        return result
    }

    private fun serializeCustomRepos(list: List<ComicRepositorySource>): String =
        list.joinToString("\n") { "${it.name}|${it.domain}" }

    private fun deserializeCustomRepos(raw: String): List<ComicRepositorySource> {
        if (raw.isBlank()) return emptyList()
        return raw.lines().mapNotNull { line ->
            val parts = line.split("|")
            if (parts.size < 2) return@mapNotNull null
            val name = parts[0].trim()
            val domain = parts[1].trim()
            if (name.isBlank() || domain.isBlank()) return@mapNotNull null
            ComicRepositorySource(
                id = "custom_${domain.hashCode()}",
                name = name,
                domain = domain,
                baseUrl = "https://$domain/",
                category = "Meu Repertório",
                description = "Repertório personalizado adicionado por você.",
                isCustom = true
            )
        }
    }

    companion object {
        fun createSaltedPasswordHash(rawPassword: String): String {
            val salt = ByteArray(16)
            SecureRandom().nextBytes(salt)
            val saltHex = salt.joinToString("") { "%02x".format(it) }
            val digestHex = sha256Hex("$saltHex:${rawPassword.trim()}")
            return "$saltHex:$digestHex"
        }

        fun verifyPasswordHash(rawPassword: String, stored: String): Boolean {
            val cleanStored = stored.trim()
            val sep = cleanStored.indexOf(':')
            if (sep <= 0) return false
            val saltHex = cleanStored.substring(0, sep)
            val expectedHex = cleanStored.substring(sep + 1)
            if (expectedHex.isBlank()) return false
            val actualHex = sha256Hex("$saltHex:${rawPassword.trim()}")
            return MessageDigest.isEqual(
                actualHex.toByteArray(Charsets.UTF_8),
                expectedHex.toByteArray(Charsets.UTF_8)
            )
        }

        fun serializeFolderPath(segments: List<String>): String =
            segments.map { it.trim().replace("\n", " ") }
                .filter { it.isNotBlank() }
                .joinToString("\n")

        fun deserializeFolderPath(raw: String): List<String> =
            if (raw.isBlank()) emptyList()
            else raw.lines().map { it.trim() }.filter { it.isNotBlank() }

        private fun sha256Hex(input: String): String {
            val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}
