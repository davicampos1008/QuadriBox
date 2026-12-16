package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.ComicEntity
import com.example.data.local.ReaderPreferences
import com.example.data.local.SaveDestination
import com.example.data.remote.DriveFileDto
import com.example.data.repository.ActiveTransfer
import com.example.data.repository.ComicRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DriveUiState(
    val shareLinkInput: String = "",
    val isDownloadingLink: Boolean = false,
    val oauthTokenInput: String = "",
    val driveSearchFilter: String = "",
    val isLoadingDriveApi: Boolean = false,
    val driveApiFiles: List<DriveFileDto> = emptyList(),
    val driveApiConnected: Boolean = false,
    val recentDriveComics: List<ComicEntity> = emptyList(),
    val activeTransfers: List<ActiveTransfer> = emptyList(),
    val saveDestination: SaveDestination = SaveDestination.ANDROID_LOCAL,
    val androidExportFolderLabel: String? = null,
    val driveRootFolderName: String = "QuadriBox",
    val statusMessage: String? = null,
    val isError: Boolean = false
)

class DriveViewModel(
    private val comicRepository: ComicRepository,
    private val readerPreferences: ReaderPreferences
) : ViewModel() {

    private val localState = MutableStateFlow(DriveUiState())

    val uiState: StateFlow<DriveUiState> = combine(
        localState,
        comicRepository.allComicsFlow,
        comicRepository.activeTransfers,
        readerPreferences.settingsFlow
    ) { state, allComics, transfers, settings ->
        state.copy(
            recentDriveComics = allComics.filter {
                it.sourceLabel.contains("Drive", ignoreCase = true) || it.driveFileId != null
            }.take(8),
            activeTransfers = transfers.values.toList(),
            saveDestination = settings.saveDestination,
            androidExportFolderLabel = settings.androidExportFolderLabel,
            driveRootFolderName = settings.driveRootFolderName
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
                    statusMessage = "Pasta Android \"$label\" definida! Novos downloads serão organizados em subpastas de série.",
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

    fun importFromSystemPicker(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            var imported = 0
            var lastSummary: String? = null
            var errorMsg: String? = null
            for (uri in uris) {
                val res = comicRepository.importFromUri(uri, sourceLabel = "Google Drive")
                res.onSuccess { saved ->
                    imported++
                    lastSummary = saved.folderSummary
                }.onFailure { err ->
                    errorMsg = err.message
                }
            }
            localState.update {
                if (imported > 0) {
                    it.copy(
                        statusMessage = if (imported == 1) {
                            "Quadrinho salvo offline! ${lastSummary.orEmpty()}"
                        } else {
                            "$imported quadrinhos puxados e organizados por série!"
                        },
                        isError = false
                    )
                } else {
                    it.copy(
                        statusMessage = errorMsg ?: "Nenhum arquivo válido foi importado.",
                        isError = true
                    )
                }
            }
        }
    }

    fun importFromFolderTree(treeUri: Uri) {
        viewModelScope.launch {
            val res = comicRepository.importFolderTree(treeUri)
            res.onSuccess { count ->
                localState.update {
                    it.copy(
                        statusMessage = "$count quadrinhos importados da pasta selecionada!",
                        isError = false
                    )
                }
            }.onFailure { err ->
                localState.update {
                    it.copy(
                        statusMessage = err.message ?: "Não foi possível importar a pasta.",
                        isError = true
                    )
                }
            }
        }
    }

    fun downloadFromDriveShareLink() {
        val link = localState.value.shareLinkInput.trim()
        if (link.isBlank()) {
            localState.update {
                it.copy(statusMessage = "Cole um link de arquivo compartilhado do Google Drive.", isError = true)
            }
            return
        }
        viewModelScope.launch {
            localState.update { it.copy(isDownloadingLink = true, statusMessage = null, isError = false) }
            val result = comicRepository.importFromDriveShareLink(link)
            result.onSuccess { saved ->
                localState.update {
                    it.copy(
                        isDownloadingLink = false,
                        shareLinkInput = "",
                        statusMessage = "\"${saved.comic.title}\" salvo! ${saved.folderSummary}",
                        isError = false
                    )
                }
            }.onFailure { err ->
                localState.update {
                    it.copy(
                        isDownloadingLink = false,
                        statusMessage = err.message ?: "Erro ao baixar do Google Drive.",
                        isError = true
                    )
                }
            }
        }
    }

    fun fetchDriveApiFiles() {
        val token = localState.value.oauthTokenInput.trim()
        val filter = localState.value.driveSearchFilter.trim()
        viewModelScope.launch {
            localState.update { it.copy(isLoadingDriveApi = true, statusMessage = null, isError = false) }
            val res = comicRepository.listDriveApiFiles(token, filter)
            res.onSuccess { files ->
                localState.update {
                    it.copy(
                        isLoadingDriveApi = false,
                        driveApiFiles = files,
                        driveApiConnected = true,
                        statusMessage = if (files.isEmpty()) {
                            "Conectado! Nenhum .CBR/.CBZ encontrado ainda no Drive."
                        } else {
                            "Conectado! ${files.size} quadrinhos encontrados no Google Drive."
                        },
                        isError = false
                    )
                }
            }.onFailure { err ->
                localState.update {
                    it.copy(
                        isLoadingDriveApi = false,
                        driveApiConnected = false,
                        statusMessage = "Falha na API Drive: ${err.message ?: "verifique o token OAuth2."}",
                        isError = true
                    )
                }
            }
        }
    }

    fun downloadDriveApiFile(file: DriveFileDto) {
        val token = localState.value.oauthTokenInput.trim()
        viewModelScope.launch {
            val res = comicRepository.downloadFromDriveApi(token, file)
            res.onSuccess { saved ->
                localState.update {
                    it.copy(
                        statusMessage = "\"${saved.comic.title}\" salvo! ${saved.folderSummary}",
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
