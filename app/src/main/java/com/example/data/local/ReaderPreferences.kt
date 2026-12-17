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

data class ReaderSettings(
    val defaultReadingMode: ReadingMode = ReadingMode.LTR,
    val pageFitMode: PageFitMode = PageFitMode.FIT_PAGE,
    val warmEyeFilter: Boolean = false,
    val tintMode: ReaderTintMode = ReaderTintMode.ORIGINAL,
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
    val libraryViewMode: LibraryViewMode = LibraryViewMode.GRID
)

class ReaderPreferences(private val context: Context) {

    private object Keys {
        val DEFAULT_READING_MODE = stringPreferencesKey("default_reading_mode")
        val PAGE_FIT_MODE = stringPreferencesKey("page_fit_mode")
        val WARM_EYE_FILTER = booleanPreferencesKey("warm_eye_filter")
        val TINT_MODE = stringPreferencesKey("reader_tint_mode")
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
            libraryViewMode = LibraryViewMode.fromString(prefs[Keys.LIBRARY_VIEW_MODE])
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
}
