package com.example.data.repository

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.example.data.archive.ComicArchiveException
import com.example.data.archive.SmartFolderMatcher
import com.example.data.remote.DriveCreateFolderRequest
import com.example.data.remote.NetworkModule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream

data class SmartSaveOutcome(
    val folderName: String,
    val matchedExisting: Boolean,
    val destinationLabel: String,
    val driveFileId: String? = null
)

class SmartStorageManager(private val context: Context) {

    /**
     * Resolves (or creates) a fuzzy-matched series folder inside the app's private offline comics directory.
     */
    fun resolveAppSeriesFolder(
        comicsRoot: File,
        seriesName: String,
        dedicatedParentFolder: String? = null
    ): Pair<File, SmartSaveOutcome> {
        comicsRoot.mkdirs()
        val baseRoot = if (!dedicatedParentFolder.isNullOrBlank()) {
            val safeParent = SmartFolderMatcher.sanitizeFolderName(dedicatedParentFolder)
            File(comicsRoot, safeParent).also { parentDir ->
                val canonicalRoot = comicsRoot.canonicalPath + File.separator
                if (!parentDir.canonicalPath.startsWith(canonicalRoot)) {
                    throw SecurityException("Nome de pasta inválido detectado.")
                }
                parentDir.mkdirs()
            }
        } else {
            comicsRoot
        }

        val existingDirs = baseRoot.listFiles()
            ?.filter { it.isDirectory }
            ?.map { it.name }
            .orEmpty()

        val match = SmartFolderMatcher.resolveFolder(seriesName, existingDirs)
        val safeName = if (match.matchedExisting) match.folderName else SmartFolderMatcher.sanitizeFolderName(match.folderName)
        val targetDir = File(baseRoot, safeName)

        // Strict path confinement check
        val canonicalBase = baseRoot.canonicalPath + File.separator
        if (!targetDir.canonicalPath.startsWith(canonicalBase) && targetDir.canonicalPath != baseRoot.canonicalPath) {
            throw SecurityException("Nome de pasta inválido detectado.")
        }
        targetDir.mkdirs()

        val displayFolder = if (!dedicatedParentFolder.isNullOrBlank()) {
            "${baseRoot.name} / ${targetDir.name}"
        } else {
            targetDir.name
        }

        return targetDir to SmartSaveOutcome(
            folderName = displayFolder,
            matchedExisting = match.matchedExisting,
            destinationLabel = "Android (App)"
        )
    }

    /**
     * Copies a verified comic archive into a fuzzy-matched (or newly created) series folder
     * inside a user-picked Android SAF directory (e.g. Downloads/HQs or SD card).
     */
    suspend fun exportToAndroidSafFolder(
        treeUriString: String,
        seriesName: String,
        sourceFile: File,
        desiredFileName: String,
        format: String
    ): Result<SmartSaveOutcome> = withContext(Dispatchers.IO) {
        runCatching {
            val treeUri = Uri.parse(treeUriString)
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootDocId)

            val existingFolders = mutableMapOf<String, String>() // name -> docId
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                while (cursor.moveToNext()) {
                    val mime = cursor.getString(mimeIdx) ?: ""
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        val name = cursor.getString(nameIdx) ?: continue
                        val id = cursor.getString(idIdx) ?: continue
                        existingFolders[name] = id
                    }
                }
            }

            val match = SmartFolderMatcher.resolveFolder(seriesName, existingFolders.keys)
            val targetFolderUri: Uri = if (match.matchedExisting && existingFolders.containsKey(match.folderName)) {
                val matchedId = existingFolders.getValue(match.folderName)
                DocumentsContract.buildDocumentUriUsingTree(treeUri, matchedId)
            } else {
                DocumentsContract.createDocument(
                    context.contentResolver,
                    rootDocUri,
                    DocumentsContract.Document.MIME_TYPE_DIR,
                    match.folderName
                ) ?: throw ComicArchiveException("Não foi possível criar a pasta \"${match.folderName}\" no Android.")
            }

            val mimeType = when {
                format.equals("PDF", ignoreCase = true) -> "application/pdf"
                format.equals("CBR", ignoreCase = true) -> "application/vnd.comicbook-rar"
                else -> "application/vnd.comicbook+zip"
            }
            val safeFileName = buildSafeArchiveFileName(desiredFileName, format)
            val createdFileUri = DocumentsContract.createDocument(
                context.contentResolver,
                targetFolderUri,
                mimeType,
                safeFileName
            ) ?: throw ComicArchiveException("Não foi possível criar o arquivo na pasta escolhida.")

            context.contentResolver.openOutputStream(createdFileUri)?.use { output ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                }
            } ?: throw ComicArchiveException("Falha ao gravar arquivo na pasta Android selecionada.")

            SmartSaveOutcome(
                folderName = match.folderName,
                matchedExisting = match.matchedExisting,
                destinationLabel = "Pasta Android"
            )
        }
    }

    /**
     * Finds an existing similar folder in Google Drive (or creates one under the root folder)
     * and uploads the verified CBZ/CBR archive via Drive REST API v3 multipart upload.
     */
    suspend fun uploadToGoogleDriveSmartFolder(
        accessToken: String,
        driveRootFolderName: String,
        seriesName: String,
        sourceFile: File,
        desiredFileName: String,
        format: String
    ): Result<SmartSaveOutcome> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanToken = accessToken.trim().removePrefix("Bearer ").trim()
            if (cleanToken.isBlank()) {
                throw ComicArchiveException("Conecte um token OAuth2 do Google Drive na aba Drive para salvar na nuvem.")
            }
            val authHeader = "Bearer $cleanToken"
            val driveApi = NetworkModule.googleDriveApi

            // 1. Fetch existing non-trashed folders in user's Drive
            val allFolders = driveApi.listFolders(
                authorization = authHeader,
                query = "mimeType = 'application/vnd.google-apps.folder' and trashed = false"
            ).files

            // 2. First check if a folder with a similar name to the series already exists anywhere in Drive
            val folderByName = allFolders.associateBy { it.name }
            val seriesMatch = SmartFolderMatcher.resolveFolder(seriesName, folderByName.keys)

            val targetFolderId: String
            val finalFolderName: String
            val matchedExisting: Boolean

            if (seriesMatch.matchedExisting && folderByName.containsKey(seriesMatch.folderName)) {
                val existing = folderByName.getValue(seriesMatch.folderName)
                targetFolderId = existing.id
                finalFolderName = existing.name
                matchedExisting = true
            } else {
                // Ensure root folder (e.g. "QuadriBox") exists or create it
                val sanitizedRoot = SmartFolderMatcher.sanitizeFolderName(driveRootFolderName)
                val existingRoot = allFolders.firstOrNull {
                    it.name.equals(sanitizedRoot, ignoreCase = true)
                }
                val rootId = existingRoot?.id ?: driveApi.createFolder(
                    authorization = authHeader,
                    body = DriveCreateFolderRequest(name = sanitizedRoot)
                ).id

                // Create the new series folder inside the root folder
                val createdSeriesFolder = driveApi.createFolder(
                    authorization = authHeader,
                    body = DriveCreateFolderRequest(
                        name = seriesMatch.folderName,
                        parents = listOf(rootId)
                    )
                )
                targetFolderId = createdSeriesFolder.id
                finalFolderName = createdSeriesFolder.name
                matchedExisting = false
            }

            // 3. Multipart upload of the verified CBR/CBZ file into targetFolderId
            val safeFileName = buildSafeArchiveFileName(desiredFileName, format)
            val archiveMime = when {
                format.equals("PDF", ignoreCase = true) -> "application/pdf"
                format.equals("CBR", ignoreCase = true) -> "application/vnd.comicbook-rar"
                else -> "application/vnd.comicbook+zip"
            }

            val metadataJson = JSONObject().apply {
                put("name", safeFileName)
                put("parents", JSONArray().put(targetFolderId))
            }.toString()

            val multipartBody = MultipartBody.Builder()
                .setType("multipart/related".toMediaType())
                .addPart(metadataJson.toRequestBody("application/json; charset=UTF-8".toMediaType()))
                .addPart(sourceFile.asRequestBody(archiveMime.toMediaType()))
                .build()

            val uploadRequest = Request.Builder()
                .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id,name")
                .header("Authorization", authHeader)
                .post(multipartBody)
                .build()

            var uploadedFileId: String? = null
            NetworkModule.okHttpClient.newCall(uploadRequest).execute().use { response ->
                if (!response.isSuccessful) {
                    val hint = if (response.code == 401 || response.code == 403) {
                        "Sem permissão de escrita no Drive (HTTP ${response.code}). Use um token com escopo drive.file ou drive."
                    } else {
                        "Falha ao enviar para o Google Drive (HTTP ${response.code})."
                    }
                    throw ComicArchiveException(hint)
                }
                val rawBody = response.body?.string().orEmpty()
                uploadedFileId = runCatching { JSONObject(rawBody).optString("id").takeIf { it.isNotBlank() } }.getOrNull()
            }

            SmartSaveOutcome(
                folderName = finalFolderName,
                matchedExisting = matchedExisting,
                destinationLabel = "Google Drive",
                driveFileId = uploadedFileId
            )
        }
    }

    private fun buildSafeArchiveFileName(desiredName: String, format: String): String {
        val ext = when {
            format.equals("PDF", ignoreCase = true) -> "pdf"
            format.equals("CBR", ignoreCase = true) -> "cbr"
            format.equals("MOBI", ignoreCase = true) -> "mobi"
            format.equals("EPUB", ignoreCase = true) -> "epub"
            else -> "cbz"
        }
        val base = desiredName
            .replace(Regex("""(?i)\.(cbz|cbr|pdf|mobi|prc|azw3?|epub|zip|rar)$"""), "")
            .let { SmartFolderMatcher.sanitizeFolderName(it) }
            .ifBlank { "quadrinho" }
        return "$base.$ext"
    }
}
