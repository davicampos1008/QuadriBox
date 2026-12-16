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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DriveBreadcrumb(
    val id: String,
    val name: String
)

data class DriveUiState(
    val shareLinkInput: String = "",
    val oauthTokenInput: String = "",
    val driveSearchFilter: String = "",
    val isLoadingDriveApi: Boolean = false,
    val connectedAccounts: List<String> = emptyList(),
    val activeAccountEmail: String? = null,
    val driveApiConnected: Boolean = false,
    val activeDriveSection: String = "root", // "root" or "shared"
    val folderBreadcrumbs: List<DriveBreadcrumb> = listOf(DriveBreadcrumb("root", "Meu Drive")),
    val driveApiFolders: List<DriveFileDto> = emptyList(),
    val driveApiFiles: List<DriveFileDto> = emptyList(),
    val recentDriveComics: List<ComicEntity> = emptyList(),
    val activeTransfers: List<ActiveTransfer> = emptyList(),
    val saveDestination: SaveDestination = SaveDestination.ANDROID_LOCAL,
    val androidExportFolderLabel: String? = null,
    val driveRootFolderName: String = "QuadriBox",
    val statusMessage: String? = null,
    val isError: Boolean = false
)

class DriveViewModel(
    private val appContext: Context,
    private val comicRepository: ComicRepository,
    private val readerPreferences: ReaderPreferences
) : ViewModel() {

    private val localState = MutableStateFlow(DriveUiState())

    val uiState: StateFlow<DriveUiState> = combine(
        localState,
        comicRepository.allComicsFlow,
        comicRepository.activeTransfers,
        readerPreferences.settingsFlow,
        comicRepository.driveAccessToken
    ) { state, allComics, transfers, settings, token ->
        state.copy(
            recentDriveComics = allComics.filter {
                it.sourceLabel.contains("Drive", ignoreCase = true) || it.driveFileId != null
            }.take(10),
            activeTransfers = transfers.values.toList(),
            saveDestination = settings.saveDestination,
            androidExportFolderLabel = settings.androidExportFolderLabel,
            driveRootFolderName = settings.driveRootFolderName,
            connectedAccounts = settings.connectedDriveAccounts,
            activeAccountEmail = state.activeAccountEmail ?: settings.activeDriveAccountEmail,
            driveApiConnected = token.isNotBlank()
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = DriveUiState()
    )

    fun onShareLinkChange(value: String) {
        localState.update { it.copy(shareLinkInput = value) }
    }

    fun onOAuthTokenChange(value: String) {
        localState.update { it.copy(oauthTokenInput = value) }
        comicRepository.setDriveAccessToken(value)
    }

    fun onDriveSearchChange(value: String) {
        localState.update { it.copy(driveSearchFilter = value) }
    }

    fun clearMessage() {
        localState.update { it.copy(statusMessage = null, isError = false) }
    }

    fun reportError(message: String) {
        localState.update { it.copy(statusMessage = message, isError = true) }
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

    fun onDriveRootFolderChange(name: String) {
        viewModelScope.launch {
            readerPreferences.setDriveRootFolderName(name)
        }
    }

    /**
     * Called right after the user accepts the native in-app Google Drive OAuth consent dialog
     * for any Google account (supports multiple linked accounts!).
     */
    fun onGoogleAccountAuthorized(email: String?, accessToken: String) {
        val cleanEmail = email?.trim()?.takeIf { it.isNotBlank() } ?: "Conta Google"
        comicRepository.setDriveAccountToken(cleanEmail, accessToken)
        viewModelScope.launch {
            readerPreferences.addConnectedDriveAccount(cleanEmail)
            localState.update {
                it.copy(
                    activeAccountEmail = cleanEmail,
                    driveApiConnected = true,
                    activeDriveSection = "root",
                    folderBreadcrumbs = listOf(DriveBreadcrumb("root", "Meu Drive")),
                    statusMessage = "Google Drive conectado ($cleanEmail)! Carregando suas pastas…",
                    isError = false
                )
            }
            browseCurrentDriveFolder()
        }
    }

    /**
     * Validates a browser-obtained Google OAuth2 access token, auto-discovers the Google account
     * email via Drive v3 `/about`, registers the account in the multi-account list, and loads Drive.
     */
    fun connectDriveAccountWithToken(rawToken: String, onConnected: () -> Unit = {}) {
        val clean = rawToken.trim().removePrefix("Bearer ").trim()
        if (clean.length < 15) {
            reportError("Cole um Access Token válido do Google Drive.")
            return
        }
        viewModelScope.launch {
            localState.update { it.copy(isLoadingDriveApi = true, statusMessage = "Verificando conta no Google Drive…", isError = false) }
            val emailResult = comicRepository.resolveDriveAccountEmail(clean)
            emailResult.onSuccess { detectedEmail ->
                onGoogleAccountAuthorized(detectedEmail, clean)
                onConnected()
            }.onFailure { err ->
                localState.update {
                    it.copy(
                        isLoadingDriveApi = false,
                        statusMessage = "Token inválido ou expirado (${err.message ?: "erro de autenticação"}). Gere um novo token no navegador.",
                        isError = true
                    )
                }
            }
        }
    }

    fun onRemoveDriveAccount(email: String) {
        comicRepository.removeDriveAccountToken(email)
        viewModelScope.launch {
            readerPreferences.removeConnectedDriveAccount(email)
            val remainingToken = comicRepository.driveAccessToken.value
            localState.update {
                it.copy(
                    activeAccountEmail = comicRepository.activeDriveAccountEmail.value,
                    driveApiConnected = remainingToken.isNotBlank(),
                    driveApiFolders = if (remainingToken.isBlank()) emptyList() else it.driveApiFolders,
                    driveApiFiles = if (remainingToken.isBlank()) emptyList() else it.driveApiFiles,
                    statusMessage = "Conta $email removida do QuadriBox.",
                    isError = false
                )
            }
        }
    }

    fun switchDriveSection(section: String) {
        val rootCrumb = if (section == "shared") {
            DriveBreadcrumb("shared", "Compartilhados")
        } else {
            DriveBreadcrumb("root", "Meu Drive")
        }
        localState.update {
            it.copy(
                activeDriveSection = section,
                driveSearchFilter = "",
                folderBreadcrumbs = listOf(rootCrumb)
            )
        }
        browseCurrentDriveFolder()
    }

    fun openDriveFolder(folder: DriveFileDto) {
        localState.update { state ->
            state.copy(
                driveSearchFilter = "",
                folderBreadcrumbs = state.folderBreadcrumbs + DriveBreadcrumb(folder.id, folder.name)
            )
        }
        browseCurrentDriveFolder()
    }

    fun navigateBreadcrumbTo(index: Int) {
        localState.update { state ->
            val trimmed = state.folderBreadcrumbs.take((index + 1).coerceAtLeast(1))
            state.copy(driveSearchFilter = "", folderBreadcrumbs = trimmed)
        }
        browseCurrentDriveFolder()
    }

    fun browseCurrentDriveFolder() {
        val state = localState.value
        val currentFolder = state.folderBreadcrumbs.lastOrNull() ?: DriveBreadcrumb("root", "Meu Drive")
        val filter = state.driveSearchFilter.trim()
        val email = state.activeAccountEmail

        viewModelScope.launch {
            localState.update { it.copy(isLoadingDriveApi = true, statusMessage = null, isError = false) }
            val result = comicRepository.browseDriveFolder(
                parentFolderId = currentFolder.id,
                searchTerm = filter,
                accountEmail = email
            )
            result.onSuccess { browsed ->
                localState.update {
                    it.copy(
                        isLoadingDriveApi = false,
                        driveApiConnected = true,
                        driveApiFolders = browsed.folders,
                        driveApiFiles = browsed.files,
                        statusMessage = if (browsed.folders.isEmpty() && browsed.files.isEmpty()) {
                            "Nenhum arquivo CBR, CBZ, PDF, MOBI, EPUB, ZIP ou RAR em \"${currentFolder.name}\"."
                        } else null,
                        isError = false
                    )
                }
            }.onFailure { err ->
                localState.update {
                    it.copy(
                        isLoadingDriveApi = false,
                        statusMessage = err.message ?: "Não foi possível listar esta pasta do Drive. Tente autorizar novamente.",
                        isError = true
                    )
                }
            }
        }
    }

    /**
     * Enqueues online-only recursive cataloging of ANY Drive folder + ALL nested subfolders
     * onto BackgroundImportService (0 MB downloaded upfront, live progress in Android top bar!).
     */
    fun catalogDriveFolderOnlineInBackground(folderId: String, folderName: String) {
        val email = localState.value.activeAccountEmail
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
                statusMessage = "Catalogando \"$folderName\" e subpastas em segundo plano (0 MB baixados)! Acompanhe na barra superior.",
                isError = false
            )
        }
    }

    /**
     * Catalogs a single listed Drive file online (0 MB downloaded until user taps to open!).
     */
    fun catalogSingleDriveFileOnline(file: DriveFileDto) {
        val currentPath = localState.value.folderBreadcrumbs.joinToString(" / ") { it.name }
        val email = localState.value.activeAccountEmail
        viewModelScope.launch {
            val res = comicRepository.catalogFromDriveLinkOrFolderOnline(
                rawLink = "https://drive.google.com/file/d/${file.id}/view"
            )
            res.onSuccess { msg ->
                localState.update { it.copy(statusMessage = "$msg ($currentPath)", isError = false) }
            }.onFailure { err ->
                localState.update {
                    it.copy(statusMessage = err.message ?: "Erro ao catalogar arquivo (${email.orEmpty()}).", isError = true)
                }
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
                it.copy(statusMessage = "Cole um link de pasta ou arquivo do Google Drive.", isError = true)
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

    fun downloadDriveApiFile(file: DriveFileDto) {
        val token = comicRepository.getDriveTokenForAccount(localState.value.activeAccountEmail)
        viewModelScope.launch {
            val res = comicRepository.downloadFromDriveApi(token, file)
            res.onSuccess { saved ->
                localState.update {
                    it.copy(
                        statusMessage = "\"${saved.comic.title}\" baixado! ${saved.folderSummary}",
                        isError = false
                    )
                }
            }.onFailure { err ->
                localState.update {
                    it.copy(
                        statusMessage = err.message ?: "Falha ao baixar arquivo do Drive.",
                        isError = true
                    )
                }
            }
        }
    }
}
