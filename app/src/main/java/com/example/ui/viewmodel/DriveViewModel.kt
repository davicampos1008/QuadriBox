package com.example.ui.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.ComicEntity
import com.example.data.local.ReaderPreferences
import com.example.data.local.SaveDestination
import com.example.data.remote.DriveFileDto
import com.example.data.repository.ActiveTransfer
import com.example.data.repository.ComicRepository
import com.example.data.service.BackgroundImportService
import com.example.data.service.BackgroundImportTask
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DriveBreadcrumb(
    val id: String,
    val name: String
)

data class DriveUiState(
    val shareLinkInput: String = "",
    val recentDriveComics: List<ComicEntity> = emptyList(),
    val activeTransfers: List<ActiveTransfer> = emptyList(),
    val saveDestination: SaveDestination = SaveDestination.ANDROID_LOCAL,
    val androidExportFolderLabel: String? = null,
    val isDriveConnected: Boolean = false,
    val isAuthorizingDrive: Boolean = false,
    val connectedDriveEmail: String? = null,
    val driveRootTab: String = "shared", // "shared" (Compartilhados comigo) or "root" (Meu Drive)
    val breadcrumbs: List<DriveBreadcrumb> = listOf(DriveBreadcrumb("shared", "Compartilhados comigo")),
    val driveSearchQuery: String = "",
    val isBrowsingDrive: Boolean = false,
    val driveFolders: List<DriveFileDto> = emptyList(),
    val driveFiles: List<DriveFileDto> = emptyList(),
    val driveBrowserError: String? = null,
    val statusMessage: String? = null,
    val isError: Boolean = false
) {
    val currentFolder: DriveBreadcrumb
        get() = breadcrumbs.lastOrNull() ?: DriveBreadcrumb(
            driveRootTab,
            if (driveRootTab == "shared") "Compartilhados comigo" else "Meu Drive"
        )
}

class DriveViewModel(
    private val appContext: Context,
    private val comicRepository: ComicRepository,
    private val readerPreferences: ReaderPreferences
) : ViewModel() {

    private val localState = MutableStateFlow(DriveUiState())

    private val authInfoFlow = combine(
        comicRepository.driveAccessToken,
        comicRepository.activeDriveAccountEmail
    ) { token, email -> token.isNotBlank() to email }

    val uiState: StateFlow<DriveUiState> = combine(
        localState,
        comicRepository.allComicsFlow,
        comicRepository.activeTransfers,
        readerPreferences.settingsFlow,
        authInfoFlow
    ) { state, allComics, transfers, settings, authInfo ->
        val safeDest = when (settings.saveDestination) {
            SaveDestination.ANDROID_SAF_FOLDER -> SaveDestination.ANDROID_SAF_FOLDER
            else -> SaveDestination.ANDROID_LOCAL
        }
        state.copy(
            recentDriveComics = allComics.filter {
                !it.isHidden && (it.sourceLabel.contains("Drive", ignoreCase = true) || it.driveFileId != null)
            }.take(10),
            activeTransfers = transfers.values.toList(),
            saveDestination = safeDest,
            androidExportFolderLabel = settings.androidExportFolderLabel,
            isDriveConnected = authInfo.first,
            connectedDriveEmail = authInfo.second
        )
    }
        .conflate()
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = DriveUiState()
        )

    fun setAuthorizingDrive(authorizing: Boolean) {
        localState.update { it.copy(isAuthorizingDrive = authorizing) }
    }

    fun onDriveAccessTokenGranted(accessToken: String) {
        viewModelScope.launch {
            localState.update { it.copy(isAuthorizingDrive = true, driveBrowserError = null) }
            val resolvedEmail = comicRepository.resolveDriveAccountEmail(accessToken)
                .getOrDefault("Conta Google Drive")
            comicRepository.setDriveAccountToken(resolvedEmail, accessToken)
            localState.update {
                it.copy(
                    isAuthorizingDrive = false,
                    driveRootTab = "shared",
                    breadcrumbs = listOf(DriveBreadcrumb("shared", "Compartilhados comigo")),
                    driveSearchQuery = "",
                    statusMessage = "Google Drive conectado ($resolvedEmail)! Agora pastas compartilhadas por amigos e links privados funcionam direto aqui.",
                    isError = false
                )
            }
            loadDriveFolder("shared")
        }
    }

    fun onDriveAuthorizationError(message: String) {
        localState.update {
            it.copy(
                isAuthorizingDrive = false,
                statusMessage = message,
                isError = true
            )
        }
    }

    fun disconnectDriveAccount() {
        val currentEmail = comicRepository.activeDriveAccountEmail.value
        if (!currentEmail.isNullOrBlank()) {
            comicRepository.removeDriveAccountToken(currentEmail)
        } else {
            comicRepository.setDriveAccessToken("")
        }
        localState.update {
            it.copy(
                driveFolders = emptyList(),
                driveFiles = emptyList(),
                driveBrowserError = null,
                driveSearchQuery = "",
                breadcrumbs = listOf(DriveBreadcrumb("shared", "Compartilhados comigo")),
                statusMessage = "Conta do Google Drive desconectada.",
                isError = false
            )
        }
    }

    fun switchDriveRootTab(rootId: String) {
        val label = if (rootId == "shared") "Compartilhados comigo" else "Meu Drive"
        localState.update {
            it.copy(
                driveRootTab = rootId,
                breadcrumbs = listOf(DriveBreadcrumb(rootId, label)),
                driveSearchQuery = "",
                driveBrowserError = null
            )
        }
        loadDriveFolder(rootId)
    }

    fun openDriveBrowserFolder(folder: DriveFileDto) {
        val targetId = folder.resolvedTargetId
        val nextCrumb = DriveBreadcrumb(targetId, folder.name.ifBlank { "Pasta" })
        localState.update { state ->
            state.copy(
                breadcrumbs = state.breadcrumbs + nextCrumb,
                driveSearchQuery = "",
                driveBrowserError = null
            )
        }
        loadDriveFolder(targetId)
    }

    fun navigateDriveBreadcrumb(index: Int) {
        val crumbs = localState.value.breadcrumbs
        if (index !in crumbs.indices) return
        val trimmed = crumbs.take(index + 1)
        localState.update {
            it.copy(
                breadcrumbs = trimmed,
                driveSearchQuery = "",
                driveBrowserError = null
            )
        }
        loadDriveFolder(trimmed.last().id)
    }

    fun navigateDriveBrowserUp() {
        val crumbs = localState.value.breadcrumbs
        if (crumbs.size <= 1) return
        navigateDriveBreadcrumb(crumbs.lastIndex - 1)
    }

    fun onDriveSearchQueryChange(query: String) {
        localState.update { it.copy(driveSearchQuery = query) }
    }

    fun searchDriveBrowser() {
        val q = localState.value.driveSearchQuery.trim()
        val folderId = localState.value.currentFolder.id
        loadDriveFolder(folderId, searchTerm = q)
    }

    fun refreshDriveBrowser() {
        val state = localState.value
        loadDriveFolder(state.currentFolder.id, searchTerm = state.driveSearchQuery.trim())
    }

    private fun loadDriveFolder(folderId: String, searchTerm: String = "") {
        viewModelScope.launch {
            localState.update { it.copy(isBrowsingDrive = true, driveBrowserError = null) }
            val result = comicRepository.browseDriveFolder(
                parentFolderId = folderId,
                searchTerm = searchTerm
            )
            result.onSuccess { browse ->
                localState.update {
                    it.copy(
                        isBrowsingDrive = false,
                        driveFolders = browse.folders,
                        driveFiles = browse.files,
                        driveBrowserError = null
                    )
                }
            }.onFailure { err ->
                localState.update {
                    it.copy(
                        isBrowsingDrive = false,
                        driveBrowserError = err.message ?: "Não foi possível carregar os itens do Google Drive."
                    )
                }
            }
        }
    }

    fun catalogDriveFolderInBackground(folderId: String, folderName: String) {
        val email = comicRepository.activeDriveAccountEmail.value
        BackgroundImportService.enqueue(
            appContext,
            BackgroundImportTask.CatalogDriveApiFolder(
                folderId = folderId,
                folderName = folderName,
                accountEmail = email
            )
        )
        localState.update {
            it.copy(
                statusMessage = "Varrendo \"$folderName\" (incluindo subpastas e atalhos) em 2º plano sem ocupar memória!",
                isError = false
            )
        }
    }

    fun catalogSingleDriveFileInBackground(file: DriveFileDto) {
        val targetId = file.resolvedTargetId
        BackgroundImportService.enqueue(
            appContext,
            BackgroundImportTask.CatalogDriveLinkOrFolder(
                rawLink = "https://drive.google.com/file/d/$targetId/view",
                label = "Catalogando \"${file.name}\""
            )
        )
        localState.update {
            it.copy(
                statusMessage = "Adicionando \"${file.name}\" na estante online (0 MB)…",
                isError = false
            )
        }
    }

    fun onShareLinkChange(value: String) {
        localState.update { it.copy(shareLinkInput = value) }
    }

    fun pasteShareLink(clipboardText: String?) {
        val clean = clipboardText?.trim().orEmpty()
        if (clean.isBlank()) {
            localState.update {
                it.copy(
                    statusMessage = "Nenhum link copiado na área de transferência. Abra o Drive, toque em Copiar link na pasta e volte aqui!",
                    isError = true
                )
            }
            return
        }
        localState.update {
            it.copy(
                shareLinkInput = clean,
                statusMessage = "Link colado! Toque em \"Varrer e Puxar Itens (Online 0 MB)\".",
                isError = false
            )
        }
    }

    fun clearMessage() {
        localState.update { it.copy(statusMessage = null, isError = false) }
    }

    fun onSelectSaveDestination(destination: SaveDestination) {
        viewModelScope.launch {
            readerPreferences.setSaveDestination(destination)
            localState.update {
                it.copy(
                    statusMessage = "Destino padrão alterado para: ${destination.labelPt}",
                    isError = false
                )
            }
        }
    }

    fun onAndroidExportFolderPicked(treeUri: Uri) {
        val label = treeUri.lastPathSegment?.substringAfterLast(':')?.ifBlank { "Pasta Android" }
            ?: "Pasta Android"
        viewModelScope.launch {
            readerPreferences.setAndroidExportFolder(treeUri.toString(), label)
            localState.update {
                it.copy(
                    statusMessage = "Pasta Android \"$label\" definida! Novos downloads serão organizados por série.",
                    isError = false
                )
            }
        }
    }

    /**
     * Enqueues a shared Google Drive folder link / file link / HTTPS link onto BackgroundImportService
     * for online-only cataloging (scans all nested subfolders & formats without downloading everything!).
     */
    fun catalogFromDriveShareLinkInBackground() {
        val link = localState.value.shareLinkInput.trim()
        if (link.isBlank()) {
            localState.update {
                it.copy(statusMessage = "Cole o link da pasta ou arquivo do Google Drive.", isError = true)
            }
            return
        }
        BackgroundImportService.enqueue(
            appContext,
            BackgroundImportTask.CatalogDriveLinkOrFolder(rawLink = link)
        )
        localState.update {
            it.copy(
                shareLinkInput = "",
                statusMessage = "Analisando link em segundo plano (sem baixar tudo)! Acompanhe o progresso na barra superior.",
                isError = false
            )
        }
    }

    /**
     * Enqueues local Android SAF folder + subfolders import + automatic ZIP/RAR unpacking in background.
     */
    fun importFromFolderTreeInBackground(treeUri: Uri) {
        BackgroundImportService.enqueue(
            appContext,
            BackgroundImportTask.CatalogLocalFolderTree(treeUri = treeUri)
        )
        localState.update {
            it.copy(
                statusMessage = "Varrendo pasta local e subpastas em segundo plano (com descompactador ZIP/RAR)! Acompanhe na barra superior.",
                isError = false
            )
        }
    }

    /**
     * Enqueues selected files (including .CBR, .CBZ, .PDF, .MOBI, .EPUB, .ZIP, .RAR) in background
     * with automatic unpacking for compressed comic bundles.
     */
    fun importFromSystemPickerInBackground(uris: List<Uri>) {
        if (uris.isEmpty()) return
        BackgroundImportService.enqueue(
            appContext,
            BackgroundImportTask.ImportLocalUris(
                uris = uris,
                sourceLabel = "Google Drive / Local",
                unpackArchives = true
            )
        )
        localState.update {
            it.copy(
                statusMessage = "${uris.size} arquivo(s) enviado(s) para importação e descompactação em segundo plano!",
                isError = false
            )
        }
    }
}
