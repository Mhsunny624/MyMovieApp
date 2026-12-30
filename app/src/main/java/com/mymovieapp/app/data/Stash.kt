package com.mymovieapp.app.data

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.InputStream

/** One scene of the user's Stash library. A video of the app is linked to it by file name + size. */
@Entity(tableName = "stash_scenes", indices = [Index("nameKey")])
data class StashScene(
    @PrimaryKey val id: Int,
    val title: String?,
    val date: String?,
    val rating: Int?,              // 0-100, as Stash keeps it
    val studio: String?,
    val tags: String,              // ", "-separated
    val fileName: String,
    val nameKey: String,           // fileName in lower case
    val size: Long,
    val sizeUnique: Boolean        // no other scene has this size: a renamed file can still be recognised
)

@Entity(tableName = "stash_performers")
data class StashPerformer(@PrimaryKey val id: Int, val name: String, val hasPhoto: Boolean, val gender: String? = null)   // gender: M, F, T (trans) or null

@Entity(tableName = "stash_links", primaryKeys = ["sceneId", "performerId"], indices = [Index("performerId")])
data class StashLink(val sceneId: Int, val performerId: Int)

/** A video of the app that matches a Stash scene, once per performer of that scene (performerId 0 = the scene has none). */
data class StashRow(
    val sceneId: Int,
    val performerId: Int,
    val videoId: Long,
    val uri: String,
    val folderUri: String?,
    val fileName: String,
    val durationMs: Long,
    val title: String?,
    val studio: String?,
    val date: String?,
    val rating: Int?,
    val tags: String
)

data class PerformerEntry(val id: Int, val name: String, val hasPhoto: Boolean, val count: Int, val gender: String? = null)

/**
 * "Import from Stash": reads the folder made by tools\stash_export.ps1 (stash.json + performers\p<id>.jpg),
 * replaces the Stash data kept in the app and copies the performer photos into the app's own storage.
 */
object StashImport {
    class Result(val scenes: Int, val performers: Int, val photos: Int)

    private interface Src {
        fun json(): String
        fun photos(): Map<String, () -> InputStream?>
        fun covers(): Map<String, () -> InputStream?>
    }

    /** Where `adb push` / a file manager can put the export so the app finds it without a picker. */
    fun defaultDir(ctx: Context): File = File(ctx.getExternalFilesDir(null), "stash_export")

    fun coverFile(ctx: Context, sceneId: Int): File = File(ctx.filesDir, "stash/scenes/s$sceneId.jpg")

    fun photoFile(ctx: Context, performerId: Int): File = File(ctx.filesDir, "stash/performers/p$performerId.jpg")

    suspend fun fromDir(ctx: Context, db: AppDb, dir: File): Result = run(ctx, db, false, object : Src {
        override fun json() = File(dir, "stash.json").readText(Charsets.UTF_8)
        override fun photos(): Map<String, () -> InputStream?> =
            File(dir, "performers").listFiles().orEmpty().associate { f -> f.name to { runCatching { f.inputStream() }.getOrNull() } }
        override fun covers(): Map<String, () -> InputStream?> =
            File(dir, "scenes").listFiles().orEmpty().associate { f -> f.name to { runCatching { f.inputStream() }.getOrNull() } }
    })

    suspend fun fromTree(ctx: Context, db: AppDb, tree: Uri): Result {
        val root = DocumentFile.fromTreeUri(ctx, tree) ?: error("Can't open that folder")
        return fromDoc(ctx, db, root, false)
    }

    /** [root] holds stash.json and performers\. merge = true adds to what is already there (one drive's data next to another's). */
    suspend fun fromDoc(ctx: Context, db: AppDb, root: DocumentFile, merge: Boolean): Result {
        return run(ctx, db, merge, object : Src {
            override fun json(): String {
                val f = root.findFile("stash.json") ?: error("stash.json not found in that folder")
                return ctx.contentResolver.openInputStream(f.uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: error("Can't read stash.json")
            }
            override fun photos(): Map<String, () -> InputStream?> =
                root.findFile("performers")?.listFiles().orEmpty().mapNotNull { f -> f.name?.let { n -> n to { runCatching { ctx.contentResolver.openInputStream(f.uri) }.getOrNull() } } }.toMap()
            override fun covers(): Map<String, () -> InputStream?> =
                root.findFile("scenes")?.listFiles().orEmpty().mapNotNull { f -> f.name?.let { n -> n to { runCatching { ctx.contentResolver.openInputStream(f.uri) }.getOrNull() } } }.toMap()
        })
    }

    /** [dirRel] is the MyMovieApp_stash folder inside a network share (backslashes). */
    suspend fun fromSmb(ctx: Context, db: AppDb, share: com.hierynomus.smbj.share.DiskShare, dirRel: String, merge: Boolean): Result {
        fun open(rel: String): InputStream? = runCatching {
            val f = share.openFile(
                rel, java.util.EnumSet.of(com.hierynomus.msdtyp.AccessMask.GENERIC_READ), null,
                com.hierynomus.mssmb2.SMB2ShareAccess.ALL, com.hierynomus.mssmb2.SMB2CreateDisposition.FILE_OPEN, null
            )
            object : java.io.FilterInputStream(f.inputStream) {
                override fun close() { try { super.close() } catch (_: Exception) {}; try { f.close() } catch (_: Exception) {} }
            } as InputStream
        }.getOrNull()
        fun names(rel: String): List<String> =
            runCatching { share.list(rel).map { it.fileName }.filter { it != "." && it != ".." } }.getOrDefault(emptyList())
        return run(ctx, db, merge, object : Src {
            override fun json(): String = open("$dirRel\\stash.json")?.use { it.readBytes().toString(Charsets.UTF_8) } ?: error("Can't read stash.json")
            override fun photos(): Map<String, () -> InputStream?> = names("$dirRel\\performers").associate { n -> n to { open("$dirRel\\performers\\$n") } }
            override fun covers(): Map<String, () -> InputStream?> = names("$dirRel\\scenes").associate { n -> n to { open("$dirRel\\scenes\\$n") } }
        })
    }

    /** Reads the data straight from a running Stash (no export folder needed). Only missing pictures are downloaded unless [force]. */
    suspend fun fromServer(ctx: Context, db: AppDb, cfg: StashServerCfg, force: Boolean): Result {
        val pack = withContext(Dispatchers.IO) { StashServer.pack(cfg) }
        return run(ctx, db, true, object : Src {
            override fun json(): String = pack.json
            override fun photos(): Map<String, () -> InputStream?> = pack.photoUrls.entries.associate { (id, url) ->
                "p$id.jpg" to { StashServer.photo(cfg, url)?.let { java.io.ByteArrayInputStream(it) } }
            }
            override fun covers(): Map<String, () -> InputStream?> = pack.sceneIds.associate { id ->
                "s$id.jpg" to { StashServer.cover(cfg, id)?.let { java.io.ByteArrayInputStream(it) } }
            }
        }, skipExisting = !force)
    }

    private suspend fun run(ctx: Context, db: AppDb, merge: Boolean, src: Src, skipExisting: Boolean = false): Result = withContext(Dispatchers.IO) {
        val j = JSONObject(src.json())
        val photos = src.photos()
        val covers = src.covers()

        val sj = j.getJSONArray("scenes")
        val sizeCount = HashMap<Long, Int>()
        for (i in 0 until sj.length()) { val z = sj.getJSONObject(i).optLong("size"); sizeCount[z] = (sizeCount[z] ?: 0) + 1 }
        val scenes = ArrayList<StashScene>()
        val links = ArrayList<StashLink>()
        for (i in 0 until sj.length()) {
            val o = sj.getJSONObject(i)
            val file = o.optString("file")
            if (file.isBlank()) continue
            val id = o.getInt("id")
            val size = o.optLong("size")
            val tags = o.optJSONArray("tags")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
            scenes += StashScene(
                id = id,
                title = o.optString("title").takeIf { it.isNotBlank() && it != "null" },
                date = o.optString("date").takeIf { it.isNotBlank() && it != "null" },
                rating = if (o.isNull("rating")) null else o.optInt("rating"),
                studio = o.optString("studio").takeIf { it.isNotBlank() && it != "null" },
                tags = tags.joinToString(", "),
                fileName = file, nameKey = file.lowercase(), size = size,
                sizeUnique = (sizeCount[size] ?: 0) == 1
            )
            o.optJSONArray("performers")?.let { a -> for (k in 0 until a.length()) links += StashLink(id, a.getInt(k)) }
        }
        val pj = j.getJSONArray("performers")
        val perfs = (0 until pj.length()).map { i ->
            val o = pj.getJSONObject(i)
            val id = o.getInt("id")
            val g = when (o.optString("gender").uppercase()) { "MALE" -> "M"; "FEMALE" -> "F"; "TRANSGENDER_MALE", "TRANSGENDER_FEMALE" -> "T"; else -> null }
            StashPerformer(id, o.optString("name"), photos.containsKey("p$id.jpg") || (merge && photoFile(ctx, id).exists()), g)
        }

        // photos first (a failure here leaves the old data untouched)
        val failedN = java.util.concurrent.atomic.AtomicInteger()
        val copiedN = java.util.concurrent.atomic.AtomicInteger()
        val gate = Semaphore(8)
        // Each picture is written under a temporary name first, so a dropped connection never leaves a half-written one.
        suspend fun copyAll(items: List<Pair<String, () -> InputStream?>>, dir: File, count: Boolean) {
            kotlinx.coroutines.coroutineScope {
                items.filter { (name, _) -> !(skipExisting && File(dir, name).let { it.exists() && it.length() > 0 }) }.map { (name, open) ->
                    async {
                        gate.withPermit {
                            val tmp = File(dir, "$name.part")
                            val ok = runCatching {
                                (open() ?: error("can't open")).use { ins -> tmp.outputStream().use { ins.copyTo(it) } }
                                if (tmp.length() == 0L) { tmp.delete(); true } else File(dir, name).let { if (it.exists()) it.delete(); tmp.renameTo(it) }
                            }.getOrDefault(false)
                            if (ok) { if (count) copiedN.incrementAndGet() } else { tmp.delete(); failedN.incrementAndGet() }
                        }
                    }
                }.awaitAll()
            }
        }

        // photos first; old pictures are only removed after every new one arrived
        val dest = File(ctx.filesDir, "stash/performers")
        dest.mkdirs()
        copyAll(perfs.mapNotNull { p -> photos["p${p.id}.jpg"]?.let { "p${p.id}.jpg" to it } }, dest, true)
        val copied = copiedN.get()

        // scene covers made by Stash
        val cdest = File(ctx.filesDir, "stash/scenes")
        cdest.mkdirs()
        copyAll(scenes.mapNotNull { s -> covers["s${s.id}.jpg"]?.let { "s${s.id}.jpg" to it } }, cdest, false)
        if (!merge && failedN.get() == 0) {
            val keepP = perfs.map { "p${it.id}.jpg" }.toSet(); dest.listFiles()?.forEach { if (it.name !in keepP) it.delete() }
            val keepC = scenes.map { "s${it.id}.jpg" }.toSet(); cdest.listFiles()?.forEach { if (it.name !in keepC) it.delete() }
        }

        val dao = db.dao()
        db.withTransaction {
            if (merge) scenes.map { it.id }.chunked(500).forEach { dao.deleteStashLinksOf(it) }
            else { dao.clearStashLinks(); dao.clearStashScenes(); dao.clearStashPerformers() }
            dao.insertStashScenes(scenes); dao.insertStashPerformers(perfs); dao.insertStashLinks(links)
        }
        // pictures that couldn't be copied: the data is saved, but the import is reported as unfinished so the next check tries again
        if (failedN.get() > 0) throw java.io.IOException("${failedN.get()} pictures couldn't be copied; they will be tried again next time")
        Result(scenes.size, perfs.size, copied)
    }

    suspend fun clear(ctx: Context, db: AppDb) = withContext(Dispatchers.IO) {
        val dao = db.dao()
        db.withTransaction { dao.clearStashLinks(); dao.clearStashScenes(); dao.clearStashPerformers() }
        File(ctx.filesDir, "stash").deleteRecursively()
    }
}

/** Drives (a folder picked once, normally the root of the USB drive) the app looks at for MyMovieApp_stash\stash.json. */
class StashDrives(ctx: Context) {
    private val sp = ctx.getSharedPreferences("stash", Context.MODE_PRIVATE)
    fun trees(): Set<String> = sp.getStringSet("trees", emptySet()).orEmpty().toSet()
    fun add(uri: String) { sp.edit().putStringSet("trees", trees() + uri).apply() }
    fun remove(uri: String) { sp.edit().putStringSet("trees", trees() - uri).remove("sig:$uri").apply() }
    fun sig(uri: String): String? = sp.getString("sig:$uri", null)
    fun setSig(uri: String, s: String?) { sp.edit().apply { if (s == null) remove("sig:$uri") else putString("sig:$uri", s) }.apply() }
    fun seeded(): Set<String> = sp.getStringSet("seeded", emptySet()).orEmpty().toSet()
    fun addSeeded(uris: Collection<String>) { sp.edit().putStringSet("seeded", seeded() + uris).apply() }
    fun clearSigs() { sp.edit().apply { sp.all.keys.filter { it.startsWith("sig:") }.forEach { remove(it) } }.apply() }
}
