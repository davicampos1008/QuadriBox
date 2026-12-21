package com.example.data.local

import android.content.Context

/**
 * Synchronous, crash-resilient local privacy guard (`SharedPreferences` backed with `.commit()`)
 * that guarantees hidden comics NEVER reappear on app startup, in offline snapshots, or during
 * stale Firebase Firestore syncs — even if the app crashes or is force-closed immediately after
 * locking a comic or folder.
 */
object HiddenVaultGuard {

    private const val PREFS_NAME = "quadribox_hidden_vault_guard"
    private const val KEY_LOCKED_IDS = "locked_comic_ids"
    private const val KEY_LOCKED_KEYS = "locked_remote_keys"
    private const val KEY_UNHIDDEN_KEYS = "explicit_unhidden_keys_v2"
    private const val UNHIDDEN_GRACE_MS = 10 * 60 * 1000L // 10 minutes for Firestore sync confirmation

    private val lock = Any()

    @Volatile
    private var cachedLockedIds: Set<Long>? = null

    @Volatile
    private var cachedLockedKeys: Set<String>? = null

    @Volatile
    private var cachedUnhiddenMap: Map<String, Long>? = null

    private fun ensureLoaded(context: Context) {
        if (cachedLockedIds != null && cachedLockedKeys != null && cachedUnhiddenMap != null) return
        synchronized(lock) {
            if (cachedLockedIds != null && cachedLockedKeys != null && cachedUnhiddenMap != null) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val ids = prefs.getStringSet(KEY_LOCKED_IDS, emptySet()).orEmpty()
                .mapNotNull { it.toLongOrNull() }
                .toSet()
            val keys = prefs.getStringSet(KEY_LOCKED_KEYS, emptySet()).orEmpty()
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .toSet()
            val now = System.currentTimeMillis()
            val unhiddenRaw = prefs.getStringSet(KEY_UNHIDDEN_KEYS, emptySet()).orEmpty()
            val unhidden = LinkedHashMap<String, Long>()
            for (entry in unhiddenRaw) {
                val sep = entry.lastIndexOf('|')
                if (sep > 0) {
                    val key = entry.substring(0, sep)
                    val ts = entry.substring(sep + 1).toLongOrNull() ?: 0L
                    if (now - ts <= UNHIDDEN_GRACE_MS) {
                        unhidden[key] = ts
                    }
                }
            }
            cachedLockedIds = ids
            cachedLockedKeys = keys
            cachedUnhiddenMap = unhidden
        }
    }

    private fun persistLocked(context: Context, commitSync: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val ids = cachedLockedIds.orEmpty().map { it.toString() }.toSet()
        val keys = cachedLockedKeys.orEmpty()
        val now = System.currentTimeMillis()
        val unhidden = cachedUnhiddenMap.orEmpty()
            .filterValues { now - it <= UNHIDDEN_GRACE_MS }
            .entries
            .map { "${it.key}|${it.value}" }
            .toSet()
        val editor = prefs.edit()
            .putStringSet(KEY_LOCKED_IDS, ids)
            .putStringSet(KEY_LOCKED_KEYS, keys)
            .putStringSet(KEY_UNHIDDEN_KEYS, unhidden)
        if (commitSync) {
            editor.commit()
        } else {
            editor.apply()
        }
    }

    private fun extractKeys(
        id: Long?,
        driveFileId: String?,
        remoteUrl: String?,
        cloudDocId: String? = null
    ): Set<String> {
        val out = LinkedHashSet<String>(4)
        if (id != null && id > 0L) out.add("id:$id")
        driveFileId?.trim()?.takeIf { it.isNotBlank() }?.let { out.add("drive:$it") }
        remoteUrl?.trim()?.takeIf { it.isNotBlank() }?.let { out.add("url:$it") }
        cloudDocId?.trim()?.takeIf { it.isNotBlank() }?.let { out.add("doc:$it") }
        return out
    }

    /**
     * Immediately marks the given comics as locked in the Hidden Folder and flushes synchronously
     * to disk so they can never reappear on restart even if the process dies milliseconds later.
     */
    fun markComicsHidden(
        context: Context?,
        comics: List<ComicEntity>,
        extraIds: Set<Long> = emptySet(),
        cloudDocIds: Collection<String> = emptyList(),
        commitSync: Boolean = true
    ) {
        if (context == null) return
        if (comics.isEmpty() && extraIds.isEmpty() && cloudDocIds.isEmpty()) return
        ensureLoaded(context)
        synchronized(lock) {
            val nextIds = cachedLockedIds.orEmpty().toMutableSet()
            val nextKeys = cachedLockedKeys.orEmpty().toMutableSet()
            val nextUnhidden = cachedUnhiddenMap.orEmpty().toMutableMap()

            for (id in extraIds) {
                if (id > 0L) {
                    nextIds.add(id)
                    nextKeys.add("id:$id")
                    nextUnhidden.remove("id:$id")
                }
            }
            for (docId in cloudDocIds) {
                val clean = docId.trim()
                if (clean.isNotBlank()) {
                    nextKeys.add("doc:$clean")
                    nextUnhidden.remove("doc:$clean")
                }
            }
            for (comic in comics) {
                if (comic.id > 0L) nextIds.add(comic.id)
                val keys = extractKeys(comic.id, comic.driveFileId, comic.remoteUrl)
                nextKeys.addAll(keys)
                keys.forEach { nextUnhidden.remove(it) }
            }
            cachedLockedIds = nextIds
            cachedLockedKeys = nextKeys
            cachedUnhiddenMap = nextUnhidden
            persistLocked(context, commitSync = commitSync)
        }
    }

    /**
     * Explicitly unlocks/restores comics out of the Hidden Folder (only called by the user inside
     * the password-protected vault) and records a grace window while Firestore updates.
     */
    fun markComicsUnhidden(
        context: Context?,
        comics: List<ComicEntity>,
        extraIds: Set<Long> = emptySet(),
        cloudDocIds: Collection<String> = emptyList(),
        commitSync: Boolean = true
    ) {
        if (context == null) return
        if (comics.isEmpty() && extraIds.isEmpty() && cloudDocIds.isEmpty()) return
        ensureLoaded(context)
        synchronized(lock) {
            val now = System.currentTimeMillis()
            val nextIds = cachedLockedIds.orEmpty().toMutableSet()
            val nextKeys = cachedLockedKeys.orEmpty().toMutableSet()
            val nextUnhidden = cachedUnhiddenMap.orEmpty().toMutableMap()

            for (id in extraIds) {
                if (id > 0L) {
                    nextIds.remove(id)
                    nextKeys.remove("id:$id")
                    nextUnhidden["id:$id"] = now
                }
            }
            for (docId in cloudDocIds) {
                val clean = docId.trim()
                if (clean.isNotBlank()) {
                    nextKeys.remove("doc:$clean")
                    nextUnhidden["doc:$clean"] = now
                }
            }
            for (comic in comics) {
                if (comic.id > 0L) nextIds.remove(comic.id)
                val keys = extractKeys(comic.id, comic.driveFileId, comic.remoteUrl)
                nextKeys.removeAll(keys)
                keys.forEach { nextUnhidden[it] = now }
            }
            cachedLockedIds = nextIds
            cachedLockedKeys = nextKeys
            cachedUnhiddenMap = nextUnhidden
            persistLocked(context, commitSync = commitSync)
        }
    }

    /**
     * Removes deleted comic IDs/keys from the guard so preferences stay compact.
     */
    fun forgetDeletedComics(context: Context?, comics: List<ComicEntity>, extraIds: Set<Long> = emptySet()) {
        if (context == null) return
        ensureLoaded(context)
        synchronized(lock) {
            val nextIds = cachedLockedIds.orEmpty().toMutableSet()
            val nextKeys = cachedLockedKeys.orEmpty().toMutableSet()
            val nextUnhidden = cachedUnhiddenMap.orEmpty().toMutableMap()
            for (id in extraIds) {
                nextIds.remove(id)
                nextKeys.remove("id:$id")
                nextUnhidden.remove("id:$id")
            }
            for (comic in comics) {
                nextIds.remove(comic.id)
                val keys = extractKeys(comic.id, comic.driveFileId, comic.remoteUrl)
                nextKeys.removeAll(keys)
                keys.forEach { nextUnhidden.remove(it) }
            }
            cachedLockedIds = nextIds
            cachedLockedKeys = nextKeys
            cachedUnhiddenMap = nextUnhidden
            persistLocked(context, commitSync = false)
        }
    }

    fun isHiddenLocked(
        context: Context?,
        id: Long? = null,
        driveFileId: String? = null,
        remoteUrl: String? = null,
        cloudDocId: String? = null
    ): Boolean {
        if (context == null) return false
        ensureLoaded(context)
        val ids = cachedLockedIds ?: return false
        val keys = cachedLockedKeys ?: return false
        if (id != null && id > 0L && id in ids) return true
        if (!driveFileId.isNullOrBlank() && "drive:${driveFileId.trim()}" in keys) return true
        if (!remoteUrl.isNullOrBlank() && "url:${remoteUrl.trim()}" in keys) return true
        if (!cloudDocId.isNullOrBlank() && "doc:${cloudDocId.trim()}" in keys) return true
        return false
    }

    fun isExplicitlyUnhiddenRecently(
        context: Context?,
        id: Long? = null,
        driveFileId: String? = null,
        remoteUrl: String? = null,
        cloudDocId: String? = null
    ): Boolean {
        if (context == null) return false
        ensureLoaded(context)
        val map = cachedUnhiddenMap ?: return false
        if (map.isEmpty()) return false
        val now = System.currentTimeMillis()
        for (key in extractKeys(id, driveFileId, remoteUrl, cloudDocId)) {
            val ts = map[key]
            if (ts != null && now - ts <= UNHIDDEN_GRACE_MS) return true
        }
        return false
    }

    fun isSnapshotItemHidden(context: Context?, item: SnapshotComicItem): Boolean =
        isHiddenLocked(
            context = context,
            id = item.id,
            driveFileId = item.driveFileId,
            remoteUrl = item.remoteUrl
        )

    /**
     * Enforces local hidden lock across any Room comic list before it reaches any ViewModel or UI.
     */
    fun enforceHiddenState(context: Context?, comics: List<ComicEntity>): List<ComicEntity> {
        if (context == null || comics.isEmpty()) return comics
        ensureLoaded(context)
        val ids = cachedLockedIds.orEmpty()
        val keys = cachedLockedKeys.orEmpty()
        if (ids.isEmpty() && keys.isEmpty()) return comics
        var changed = false
        val out = ArrayList<ComicEntity>(comics.size)
        for (c in comics) {
            if (!c.isHidden && isHiddenLocked(context, c.id, c.driveFileId, c.remoteUrl)) {
                out.add(c.copy(isHidden = true))
                changed = true
            } else {
                out.add(c)
            }
        }
        return if (changed) out else comics
    }

    /**
     * Resolves the authoritative hidden flag during Firestore cloud reconciliation so a stale
     * cloud document (`hidden = false` or `null`) can NEVER resurrect a locally locked item onto
     * the public shelf.
     */
    fun resolveMergedHiddenState(
        lockedLocally: Boolean,
        explicitlyUnhiddenRecently: Boolean,
        localIsHidden: Boolean,
        cloudHidden: Boolean?
    ): Boolean {
        if (lockedLocally) return true
        if (explicitlyUnhiddenRecently) return false
        if (localIsHidden && cloudHidden != true) {
            // Never allow stale cloud `false`/`null` to silently reveal a comic that is already hidden locally
            return true
        }
        return cloudHidden ?: localIsHidden
    }

    /**
     * Seeds the guard from already-hidden local Room rows (e.g. after app upgrade) so Frame-1
     * snapshots and Firestore merges always respect pre-existing hidden items too.
     */
    fun seedFromHiddenRoomComics(context: Context?, comics: List<ComicEntity>) {
        if (context == null || comics.isEmpty()) return
        val hiddenOnes = comics.filter { it.isHidden }
        if (hiddenOnes.isEmpty()) return
        ensureLoaded(context)
        val existingIds = cachedLockedIds.orEmpty()
        val missing = hiddenOnes.filter { it.id !in existingIds }
        if (missing.isNotEmpty()) {
            markComicsHidden(context, missing, commitSync = false)
        }
    }
}
