package com.example.data.remote

import android.util.Log
import androidx.annotation.Keep
import com.example.data.archive.ComicMetadataParser
import com.example.data.local.ComicEntity
import com.example.data.local.ReadingMode
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.ServerTimestamp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.security.MessageDigest
import java.util.concurrent.Executors

data class CloudComicsSnapshot(
    val comics: List<CloudComic>,
    val isFromCache: Boolean,
    val hasPendingWrites: Boolean
)

@Keep
@IgnoreExtraProperties
data class CloudComic(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val seriesName: String = "",
    val folderName: String = "",
    val folderPath: String = "",
    val author: String = "",
    val format: String = "CBZ",
    val volumeNumber: Int? = null,
    val remoteUrl: String? = null,
    val thumbnailUrl: String? = null,
    val sourceLabel: String = "Dispositivo",
    val driveAccountEmail: String? = null,
    val driveAuthRequired: Boolean = false,
    val compressedBundle: Boolean = false,
    val fileSizeBytes: Long = 0L,
    val totalPages: Int = 0,
    val currentPage: Int = 0,
    val completed: Boolean = false,
    val favorite: Boolean = false,
    val hidden: Boolean? = null,
    val bookmarks: String = "",
    val readingMode: String = ReadingMode.LTR.name,
    val lastReadAtMs: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

/**
 * Real-time Firebase Firestore cloud catalog & cross-device reading sync repository.
 * Uses the provisioned database instance (`R.string.firestore_database_id`) and mirrors
 * `/users/{userId}` and `/users/{userId}/comics/{comicId}` rules strictly.
 */
class FirestoreComicSyncRepository(
    private val firestore: FirebaseFirestore
) {
    private val supportedFormats = setOf("CBZ", "CBR", "PDF", "MOBI", "EPUB", "ZIP", "RAR")
    private val supportedReadingModes = setOf("LTR", "RTL", "WEBTOON")
    private val snapshotExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "quadribox-firestore-snap").apply { isDaemon = true }
    }

    fun currentUserId(): String? = Firebase.auth.currentUser?.uid

    /**
     * Generates a deterministic, rules-valid Firestore document ID (`^[a-zA-Z0-9_\-]+$`, max 128 chars)
     * so the same comic imported on two devices resolves to the exact same Firestore document.
     */
    fun computeCloudDocId(comic: ComicEntity): String {
        val driveId = comic.driveFileId?.trim().orEmpty()
        val remote = comic.remoteUrl?.trim().orEmpty()
        val canonicalKey = when {
            driveId.isNotBlank() -> "drive:$driveId"
            remote.isNotBlank() -> "url:$remote"
            else -> {
                val folder = ComicMetadataParser.extractCleanFolderName(comic.title, comic.seriesName)
                "local:${folder.lowercase()}|${comic.title.trim().lowercase()}|${comic.volumeNumber ?: -1}|${comic.format.uppercase()}"
            }
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(canonicalKey.toByteArray(Charsets.UTF_8))
        val hex = digest.take(12).joinToString("") { "%02x".format(it) }
        return "c_$hex"
    }

    suspend fun upsertUserProfile(user: FirebaseUser): Result<Unit> {
        val uid = user.uid
        val path = "users/$uid"
        return try {
            val docRef = firestore.collection("users").document(uid)
            val snap = docRef.get().await()
            val displayName = (user.displayName?.trim()?.takeIf { it.isNotBlank() }
                ?: user.email?.substringBefore('@')?.takeIf { it.isNotBlank() }
                ?: "Leitor QuadriBox").take(120)
            val email = user.email?.trim()?.take(200)
            val photoUrl = user.photoUrl?.toString()?.take(500)

            if (snap.exists()) {
                val updateData = mapOf<String, Any?>(
                    "displayName" to displayName,
                    "email" to email,
                    "photoUrl" to photoUrl,
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.update(updateData).await()
            } else {
                val createData = mapOf<String, Any?>(
                    "userId" to uid,
                    "displayName" to displayName,
                    "email" to email,
                    "photoUrl" to photoUrl,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.set(createData).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed upserting profile at $path: ${e.message}")
            Result.failure(e)
        }
    }

    /**
     * Streams the user's salted Secret Folder password hash from `/users/{userId}` in real time
     * so every device signed into the same Google account shares the exact same vault password.
     */
    fun observeUserHiddenPasswordHash(userId: String): Flow<String?> = callbackFlow {
        val path = "users/$userId"
        val docRef = firestore.collection("users").document(userId)
        val registration = docRef.addSnapshotListener(snapshotExecutor) { snapshot, error ->
            if (error != null) {
                Log.w(TAG, "Profile snapshot listener error on $path: ${error.code} - ${error.message}")
                close(error)
                return@addSnapshotListener
            }
            val hash = runCatching {
                snapshot?.getString("hiddenPasswordHash")
                    ?.trim()
                    ?.takeIf { it.contains(':') && it.length in 16..200 }
            }.getOrNull()
            trySend(hash)
        }
        awaitClose { registration.remove() }
    }

    suspend fun fetchHiddenPasswordHashOnce(userId: String): Result<String?> {
        val path = "users/$userId"
        return try {
            val snap = firestore.collection("users").document(userId).get().await()
            val hash = snap.getString("hiddenPasswordHash")
                ?.trim()
                ?.takeIf { it.contains(':') && it.length in 16..200 }
            Result.success(hash)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed fetching hiddenPasswordHash at $path: ${e.message}")
            Result.failure(e)
        }
    }

    suspend fun syncHiddenPasswordHash(passwordHash: String): Result<Unit> {
        val user = Firebase.auth.currentUser ?: return Result.success(Unit)
        val cleanHash = passwordHash.trim()
        if (!cleanHash.contains(':') || cleanHash.length !in 16..200) {
            return Result.failure(IllegalArgumentException("Hash de senha inválido."))
        }
        val uid = user.uid
        val path = "users/$uid"
        return try {
            val docRef = firestore.collection("users").document(uid)
            val snap = docRef.get().await()
            if (snap.exists()) {
                docRef.update(
                    mapOf(
                        "hiddenPasswordHash" to cleanHash,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                val displayName = (user.displayName?.trim()?.takeIf { it.isNotBlank() }
                    ?: user.email?.substringBefore('@')?.takeIf { it.isNotBlank() }
                    ?: "Leitor QuadriBox").take(120)
                val createData = mapOf<String, Any?>(
                    "userId" to uid,
                    "displayName" to displayName,
                    "email" to user.email?.trim()?.take(200),
                    "photoUrl" to user.photoUrl?.toString()?.take(500),
                    "hiddenPasswordHash" to cleanHash,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.set(createData).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed syncing hiddenPasswordHash at $path: ${e.message}")
            Result.failure(e)
        }
    }

    /**
     * Streams all cloud comics for the authenticated user in real time, including Firestore metadata
     * (`isFromCache` / `hasPendingWrites`) so local reconciliation only prunes removed items on
     * authoritative server-confirmed snapshots.
     */
    fun observeUserComicsSnapshots(userId: String): Flow<CloudComicsSnapshot> = callbackFlow {
        val path = "users/$userId/comics"
        val query = firestore.collection("users")
            .document(userId)
            .collection("comics")
            .orderBy("updatedAt", Query.Direction.DESCENDING)
            .limit(10000)

        val registration = query.addSnapshotListener(snapshotExecutor) { snapshot, error ->
            if (error != null) {
                Log.e(TAG, "Snapshot listener error on $path: ${error.code} - ${error.message}")
                close(error)
                return@addSnapshotListener
            }
            val docs = snapshot?.documents.orEmpty()
            val comics = ArrayList<CloudComic>(docs.size)
            for (doc in docs) {
                val parsed = parseCloudComicSafely(doc)
                if (parsed != null) comics.add(parsed)
            }
            val isFromCache = snapshot?.metadata?.isFromCache ?: true
            val hasPendingWrites = snapshot?.metadata?.hasPendingWrites() ?: false
            trySend(
                CloudComicsSnapshot(
                    comics = comics,
                    isFromCache = isFromCache,
                    hasPendingWrites = hasPendingWrites
                )
            )
        }
        awaitClose { registration.remove() }
    }

    private fun parseCloudComicSafely(doc: DocumentSnapshot): CloudComic? = runCatching {
        val data = doc.data ?: return null
        fun str(key: String, default: String = ""): String =
            (data[key] as? String)?.trim() ?: default
        fun strOrNull(key: String): String? =
            (data[key] as? String)?.trim()?.takeIf { it.isNotBlank() }
        fun numInt(key: String, default: Int = 0): Int = when (val v = data[key]) {
            is Number -> v.toInt()
            is String -> v.toIntOrNull() ?: default
            else -> default
        }
        fun numIntOrNull(key: String): Int? = when (val v = data[key]) {
            is Number -> v.toInt()
            is String -> v.toIntOrNull()
            else -> null
        }
        fun numLong(key: String, default: Long = 0L): Long = when (val v = data[key]) {
            is Number -> v.toLong()
            is String -> v.toLongOrNull() ?: default
            else -> default
        }
        fun boolVal(key: String, default: Boolean = false): Boolean = when (val v = data[key]) {
            is Boolean -> v
            is String -> v.equals("true", ignoreCase = true)
            else -> default
        }
        fun boolOrNull(key: String): Boolean? = when (val v = data[key]) {
            is Boolean -> v
            is String -> when {
                v.equals("true", ignoreCase = true) -> true
                v.equals("false", ignoreCase = true) -> false
                else -> null
            }
            else -> null
        }
        CloudComic(
            id = doc.id,
            userId = str("userId"),
            title = str("title"),
            seriesName = str("seriesName"),
            folderName = str("folderName"),
            folderPath = str("folderPath"),
            author = str("author"),
            format = str("format", "CBZ").ifBlank { "CBZ" },
            volumeNumber = numIntOrNull("volumeNumber"),
            remoteUrl = strOrNull("remoteUrl"),
            thumbnailUrl = strOrNull("thumbnailUrl"),
            sourceLabel = str("sourceLabel", "Dispositivo").ifBlank { "Dispositivo" },
            driveAccountEmail = strOrNull("driveAccountEmail"),
            driveAuthRequired = boolVal("driveAuthRequired", false),
            compressedBundle = boolVal("compressedBundle", false),
            fileSizeBytes = numLong("fileSizeBytes", 0L).coerceAtLeast(0L),
            totalPages = numInt("totalPages", 0).coerceIn(0, 50000),
            currentPage = numInt("currentPage", 0).coerceIn(0, 50000),
            completed = boolVal("completed", false),
            favorite = boolVal("favorite", false),
            hidden = boolOrNull("hidden"),
            bookmarks = str("bookmarks"),
            readingMode = str("readingMode", ReadingMode.LTR.name).ifBlank { ReadingMode.LTR.name },
            lastReadAtMs = numLong("lastReadAtMs", 0L).coerceAtLeast(0L),
            createdAt = runCatching {
                doc.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }.getOrNull(),
            updatedAt = runCatching {
                doc.getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }.getOrNull()
        )
    }.getOrNull()

    /**
     * Streams all cloud comics for the authenticated user in real time.
     * Caller MUST only collect this flow when `userId` is authenticated (gated by `key(user.uid)`).
     */
    fun observeUserComics(userId: String): Flow<List<CloudComic>> =
        observeUserComicsSnapshots(userId).map { it.comics }

    /**
     * Fetches existing cloud document IDs once so startup sync only uploads comics that are
     * genuinely missing from Firestore instead of rewriting the entire library on every launch.
     * Returns Result.failure on network/permission errors so callers never accidentally re-upload everything.
     */
    suspend fun fetchExistingCloudDocIds(userId: String): Result<Set<String>> {
        return try {
            val snap = firestore.collection("users")
                .document(userId)
                .collection("comics")
                .limit(10000)
                .get()
                .await()
            Result.success(snap.documents.map { it.id }.toSet())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed fetching existing cloud doc IDs: ${e.message}")
            Result.failure(e)
        }
    }

    private fun buildMutableFields(comic: ComicEntity): Map<String, Any?> {
        val containingFolder = ComicMetadataParser.extractContainingFolderName(
            folderPath = comic.folderPath,
            fallbackSeries = comic.seriesName
        ).take(200).ifBlank { "Avulsos" }
        val safeTitle = comic.title.trim().take(300).ifBlank { "Quadrinho Sem Título" }
        val safeSeries = comic.seriesName.trim().take(200).ifBlank { containingFolder }
        val safeFolderPath = comic.folderPath.trim().take(500).ifBlank { safeSeries }
        val safeAuthor = comic.author.trim().take(200)
        val safeFormat = comic.format.trim().uppercase().let { if (it in supportedFormats) it else "CBZ" }
        val safeVolume = comic.volumeNumber?.coerceIn(0, 99999)
        val safeRemoteUrl = (comic.remoteUrl?.trim()?.takeIf { it.isNotBlank() }
            ?: comic.driveFileId?.trim()?.takeIf { it.isNotBlank() }?.let { id ->
                if (comic.isDriveAuthRequired) {
                    "https://www.googleapis.com/drive/v3/files/$id?alt=media&supportsAllDrives=true"
                } else {
                    "https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t"
                }
            })?.take(2000)
        val safeThumbUrl = (comic.thumbnailUrl?.trim()?.takeIf { it.isNotBlank() }
            ?: comic.driveFileId?.trim()?.takeIf { it.isNotBlank() }?.let { id ->
                "https://drive.google.com/thumbnail?id=$id&sz=w400"
            })?.take(2000)
        val safeSource = comic.sourceLabel.trim().take(120).ifBlank { "Dispositivo" }
        val safeDriveEmail = comic.driveAccountEmail?.trim()?.takeIf { it.isNotBlank() }?.take(200)
        val safeReadingMode = comic.readingMode.trim().uppercase().let {
            if (it in supportedReadingModes) it else ReadingMode.LTR.name
        }
        val safeTotalPages = comic.totalPages.coerceIn(0, 50000)
        val safeCurrentPage = comic.currentPage.coerceIn(0, 50000)
        val safeFileSize = comic.fileSizeBytes.coerceAtLeast(0L)
        val safeBookmarks = comic.bookmarkedPagesCsv.trim().take(2000)
        val safeLastRead = (comic.lastReadAt ?: 0L).coerceAtLeast(0L)

        return mapOf(
            "title" to safeTitle,
            "seriesName" to safeSeries,
            "folderName" to containingFolder,
            "folderPath" to safeFolderPath,
            "author" to safeAuthor,
            "format" to safeFormat,
            "volumeNumber" to safeVolume,
            "remoteUrl" to safeRemoteUrl,
            "thumbnailUrl" to safeThumbUrl,
            "sourceLabel" to safeSource,
            "driveAccountEmail" to safeDriveEmail,
            "driveAuthRequired" to comic.isDriveAuthRequired,
            "compressedBundle" to comic.isCompressedBundle,
            "fileSizeBytes" to safeFileSize,
            "totalPages" to safeTotalPages,
            "currentPage" to safeCurrentPage,
            "completed" to comic.isCompleted,
            "favorite" to comic.isFavorite,
            "hidden" to comic.isHidden,
            "bookmarks" to safeBookmarks,
            "readingMode" to safeReadingMode,
            "lastReadAtMs" to safeLastRead,
            "updatedAt" to FieldValue.serverTimestamp()
        )
    }

    /**
     * Uploads a list of newly detected local comics that do not yet exist in Firestore using
     * chunked WriteBatches (200 docs/batch) for fast, silent background sync with minimal overhead.
     * Falls back per-document only if a chunk hits a concurrent-create race condition.
     */
    suspend fun uploadMissingComicsBatch(
        comics: List<ComicEntity>,
        knownExistingDocIds: Set<String>? = null,
        onProgress: (synced: Int, total: Int) -> Unit = { _, _ -> }
    ): Int {
        val uid = currentUserId() ?: return 0
        if (comics.isEmpty()) return 0

        val collectionRef = firestore.collection("users")
            .document(uid)
            .collection("comics")

        val existingIds = knownExistingDocIds
            ?: fetchExistingCloudDocIds(uid).getOrDefault(emptySet())
        val uniqueNewComics = comics
            .distinctBy { computeCloudDocId(it) }
            .filter { computeCloudDocId(it) !in existingIds }
        if (uniqueNewComics.isEmpty()) return 0

        var synced = 0
        val total = uniqueNewComics.size
        val chunks = uniqueNewComics.chunked(200)
        for (chunk in chunks) {
            val batchResult = try {
                val batch = firestore.batch()
                for (comic in chunk) {
                    val docId = computeCloudDocId(comic)
                    val createPayload = (buildMutableFields(comic) + mapOf(
                        "userId" to uid,
                        "createdAt" to FieldValue.serverTimestamp()
                    )).filterValues { it != null }
                    batch.set(collectionRef.document(docId), createPayload)
                }
                batch.commit().await()
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Batch create skipped/fallback for ${chunk.size} comics: ${e.message}")
                false
            }

            if (batchResult) {
                synced += chunk.size
                onProgress(synced, total)
            } else {
                // Only retry a small failed chunk; never stall for thousands of sequential reads
                if (chunk.size <= 40) {
                    for (comic in chunk) {
                        if (syncComicToCloud(comic, preferDirectCreate = false).isSuccess) {
                            synced++
                        }
                    }
                }
                onProgress(synced, total)
            }
        }
        return synced
    }

    /**
     * Creates or updates a comic document in `/users/{uid}/comics/{comicId}`,
     * preserving `createdAt` and `userId` on updates per security rules.
     */
    suspend fun syncComicToCloud(
        comic: ComicEntity,
        preferDirectCreate: Boolean = false
    ): Result<Unit> {
        val uid = currentUserId() ?: return Result.success(Unit)
        val docId = computeCloudDocId(comic)
        val path = "users/$uid/comics/$docId"
        return try {
            val docRef = firestore.collection("users")
                .document(uid)
                .collection("comics")
                .document(docId)

            val mutableFields = buildMutableFields(comic)
            val createPayload = (mutableFields + mapOf(
                "userId" to uid,
                "createdAt" to FieldValue.serverTimestamp()
            )).filterValues { it != null }

            fun buildSafeUpdatePayload(existingSnap: DocumentSnapshot?): Map<String, Any> {
                val merged = mutableFields.toMutableMap()
                if (existingSnap != null && existingSnap.exists()) {
                    // Never let a Drive rescan or download on another device accidentally unhide a locked comic;
                    // only explicit `syncComicsHiddenStateToCloud(..., isHidden = false)` unhides items.
                    val existingHidden = existingSnap.getBoolean("hidden") == true
                    merged["hidden"] = existingHidden || comic.isHidden

                    // Preserve newer reading progress & metadata already saved from another device
                    val existingLastRead = existingSnap.getLong("lastReadAtMs") ?: 0L
                    val localLastRead = (comic.lastReadAt ?: 0L).coerceAtLeast(0L)
                    val existingTotalPages = (existingSnap.getLong("totalPages") ?: 0L).toInt().coerceIn(0, 50000)
                    val localTotalPages = comic.totalPages.coerceIn(0, 50000)
                    merged["totalPages"] = maxOf(existingTotalPages, localTotalPages)

                    if (existingLastRead > localLastRead) {
                        merged["currentPage"] = (existingSnap.getLong("currentPage") ?: 0L).toInt().coerceIn(0, 50000)
                        merged["completed"] = existingSnap.getBoolean("completed") == true
                        merged["lastReadAtMs"] = existingLastRead
                        merged["favorite"] = (existingSnap.getBoolean("favorite") == true) || comic.isFavorite
                        val existingMode = existingSnap.getString("readingMode")?.trim()?.uppercase()
                        if (existingMode in supportedReadingModes && existingMode != null) {
                            merged["readingMode"] = existingMode
                        }
                    } else {
                        merged["completed"] = comic.isCompleted || (existingSnap.getBoolean("completed") == true && localLastRead == 0L)
                        merged["favorite"] = comic.isFavorite || (existingSnap.getBoolean("favorite") == true)
                    }

                    val existingBookmarks = existingSnap.getString("bookmarks").orEmpty()
                    if (existingBookmarks.isNotBlank()) {
                        val combinedBookmarks = (comic.bookmarkedPages + existingBookmarks.split(",").mapNotNull { it.trim().toIntOrNull() })
                            .sorted()
                            .joinToString(",")
                            .take(2000)
                        merged["bookmarks"] = combinedBookmarks
                    }
                }
                return merged.filterValues { it != null }.mapValues { it.value as Any }
            }

            if (preferDirectCreate) {
                try {
                    docRef.set(createPayload).await()
                } catch (e: FirebaseFirestoreException) {
                    if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                        // Document already exists (rules enforce immutable createdAt): read first to preserve hidden=true & progress
                        val snap = runCatching { docRef.get().await() }.getOrNull()
                        docRef.update(buildSafeUpdatePayload(snap)).await()
                    } else {
                        throw e
                    }
                }
            } else {
                val snap = docRef.get().await()
                if (snap.exists()) {
                    docRef.update(buildSafeUpdatePayload(snap)).await()
                } else {
                    docRef.set(createPayload).await()
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseFirestoreException) {
            Log.e(TAG, "Firestore sync error on $path: ${e.code} - ${e.message}")
            Result.failure(e)
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected sync error on $path: ${e.message}")
            Result.failure(e)
        }
    }

    /**
     * Lightweight progress/favorites/bookmarks update matching the exact allowed progress keys in firestore.rules.
     * Falls back to full `syncComicToCloud` if the comic hasn't been uploaded yet.
     */
    suspend fun syncReadingStateToCloud(comic: ComicEntity): Result<Unit> {
        val uid = currentUserId() ?: return Result.success(Unit)
        val docId = computeCloudDocId(comic)
        val path = "users/$uid/comics/$docId"
        return try {
            val docRef = firestore.collection("users")
                .document(uid)
                .collection("comics")
                .document(docId)

            val safeReadingMode = comic.readingMode.trim().uppercase().let {
                if (it in supportedReadingModes) it else ReadingMode.LTR.name
            }
            val payload = mutableMapOf<String, Any>(
                "currentPage" to comic.currentPage.coerceIn(0, 50000),
                "totalPages" to comic.totalPages.coerceIn(0, 50000),
                "completed" to comic.isCompleted,
                "favorite" to comic.isFavorite,
                "bookmarks" to comic.bookmarkedPagesCsv.trim().take(2000),
                "readingMode" to safeReadingMode,
                "lastReadAtMs" to (comic.lastReadAt ?: System.currentTimeMillis()).coerceAtLeast(0L),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (comic.isHidden) {
                payload["hidden"] = true
            }
            docRef.update(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseFirestoreException) {
            if (e.code == FirebaseFirestoreException.Code.NOT_FOUND) {
                syncComicToCloud(comic)
            } else {
                Log.e(TAG, "Firestore progress sync error on $path: ${e.code} - ${e.message}")
                Result.failure(e)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected progress sync error on $path: ${e.message}")
            Result.failure(e)
        }
    }

    suspend fun deleteComicFromCloud(comic: ComicEntity): Result<Unit> {
        val uid = currentUserId() ?: return Result.success(Unit)
        val docId = computeCloudDocId(comic)
        val path = "users/$uid/comics/$docId"
        return try {
            firestore.collection("users")
                .document(uid)
                .collection("comics")
                .document(docId)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed deleting cloud comic $path: ${e.message}")
            Result.failure(e)
        }
    }

    suspend fun deleteComicsFromCloudBatch(comics: List<ComicEntity>): Int {
        val uid = currentUserId() ?: return 0
        if (comics.isEmpty()) return 0
        val collectionRef = firestore.collection("users")
            .document(uid)
            .collection("comics")
        var deletedCount = 0
        val docIds = comics.map { computeCloudDocId(it) }.distinct()
        for (chunk in docIds.chunked(200)) {
            val chunkOk = try {
                val batch = firestore.batch()
                for (docId in chunk) {
                    batch.delete(collectionRef.document(docId))
                }
                batch.commit().await()
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Batch delete fallback for ${chunk.size} comics: ${e.message}")
                false
            }
            if (chunkOk) {
                deletedCount += chunk.size
            } else {
                for (docId in chunk) {
                    try {
                        collectionRef.document(docId).delete().await()
                        deletedCount++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }
            }
        }
        return deletedCount
    }

    /**
     * Syncs locked/hidden state (`hidden = true/false`) for one or more comics across all devices
     * signed into the same account. Uses chunked WriteBatches and falls back to full document upsert
     * if any comic had not yet been uploaded to Firestore.
     */
    suspend fun syncComicsHiddenStateToCloud(
        comics: List<ComicEntity>,
        isHidden: Boolean
    ): Result<Unit> {
        val uid = currentUserId() ?: return Result.success(Unit)
        if (comics.isEmpty()) return Result.success(Unit)
        val collectionRef = firestore.collection("users")
            .document(uid)
            .collection("comics")

        val uniqueComics = comics.distinctBy { computeCloudDocId(it) }
        var lastError: Exception? = null

        for (chunk in uniqueComics.chunked(200)) {
            val batchOk = try {
                val batch = firestore.batch()
                val updatePayload = mapOf<String, Any>(
                    "hidden" to isHidden,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                for (comic in chunk) {
                    val docId = computeCloudDocId(comic)
                    batch.update(collectionRef.document(docId), updatePayload)
                }
                batch.commit().await()
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Batch hidden update fallback for ${chunk.size} comics: ${e.message}")
                false
            }

            if (!batchOk) {
                for (comic in chunk) {
                    val docId = computeCloudDocId(comic)
                    val res = try {
                        collectionRef.document(docId).update(
                            mapOf<String, Any>(
                                "hidden" to isHidden,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        ).await()
                        Result.success(Unit)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: FirebaseFirestoreException) {
                        if (e.code == FirebaseFirestoreException.Code.NOT_FOUND) {
                            syncComicToCloud(comic.copy(isHidden = isHidden), preferDirectCreate = false)
                        } else {
                            Result.failure(e)
                        }
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                    if (res.isFailure) {
                        lastError = res.exceptionOrNull() as? Exception
                    }
                }
            }
        }
        return if (lastError == null) Result.success(Unit) else Result.failure(lastError)
    }

    companion object {
        private const val TAG = "FirestoreComicSync"
    }
}
