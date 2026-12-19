package com.example.ui.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.ComicEntity
import com.example.data.local.ReaderPreferences
import com.example.data.local.SaveDestination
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

data class DriveUiState(
    val shareLinkInput: String = "",
    val recentDriveComics: List<ComicEntity> = emptyList(),
    val activeTransfers: List<ActiveTransfer> = emptyList(),
    val saveDestination: SaveDestination = SaveDestination.ANDROID_LOCAL,
    val androidExportFolderLabel: String? = null,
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
        readerPreferences.settingsFlow
    ) { state, allComics, transfers, settings ->
        val safeDest = when (settings.saveDestination) {
            SaveDestination.ANDROID_SAF_FOLDER -> SaveDestination.ANDROID_SAF_FOLDER
            else -> SaveDestination.ANDROID_LOCAL
        }
        state.copy(
            recentDriveComics = allComics.filter {
                it.sourceLabel.contains("Drive", ignoreCase = true) || it.driveFileId != null
            }.take(10),
            activeTransfers = transfers.values.toList(),
            saveDestination = safeDest,
            androidExportFolderLabel = settings.androidExportFolderLabel
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = DriveUiState()
    )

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
