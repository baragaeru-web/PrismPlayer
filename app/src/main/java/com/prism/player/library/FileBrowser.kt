package com.prism.player.library

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** 端末のストレージ(内部ストレージ / SDカード / USBメモリ) */
data class StorageRoot(
    val label: String,
    val dir: File,
    val kind: Kind,
) {
    enum class Kind { INTERNAL, SD_CARD, USB }
}

/** ブラウザーで今いる場所 */
sealed interface Place {
    val name: String
    val rootLabel: String

    /** 実ファイルパスで辿る(内部ストレージ・SDカード・USB) */
    data class Dir(val file: File, val root: StorageRoot) : Place {
        override val name: String get() = if (file == root.dir) root.label else file.name
        override val rootLabel: String get() = root.label
        val isRoot: Boolean get() = file == root.dir
        val relativePath: String
            get() = file.absolutePath.removePrefix(root.dir.absolutePath).trimStart('/')
    }

    /** Android標準のフォルダ選択(SAF)で許可されたフォルダを辿る */
    data class Tree(
        val tree: Uri,
        val docId: String,
        override val name: String,
        override val rootLabel: String,
        val parent: Tree? = null,
    ) : Place
}

data class BrowserEntry(
    val name: String,
    val isDir: Boolean,
    /** フォルダなら移動先 */
    val place: Place? = null,
    /** ファイルなら再生する Uri */
    val uri: Uri? = null,
    val path: String? = null,
    val lrc: Uri? = null,
)

class FileBrowser(context: Context) {

    private val ctx = context.applicationContext
    private val library = MusicLibrary.get(ctx)

    // ------------------------------------------------------------------ ストレージ一覧

    fun storageRoots(): List<StorageRoot> {
        val sm = ctx.getSystemService(StorageManager::class.java)
        val roots = ArrayList<StorageRoot>()
        if (Build.VERSION.SDK_INT >= 30) {
            for (v in sm.storageVolumes) {
                val dir = v.directory ?: continue // マウントされていない
                roots += StorageRoot(v.getDescription(ctx), dir, kindOf(v.isPrimary, v.isRemovable, v.getDescription(ctx)))
            }
        } else {
            // API 26〜29: アプリ専用フォルダのパスから各ボリュームのルートを割り出す
            for (f in ctx.getExternalFilesDirs(null)) {
                if (f == null) continue
                val rootPath = f.absolutePath.substringBefore("/Android/data")
                val root = File(rootPath)
                val vol = sm.getStorageVolume(root)
                val desc = vol?.getDescription(ctx) ?: root.name
                val primary = vol?.isPrimary ?: (rootPath == Environment.getExternalStorageDirectory().absolutePath)
                val removable = vol?.isRemovable ?: !primary
                roots += StorageRoot(desc, root, kindOf(primary, removable, desc))
            }
        }
        return roots
            .distinctBy { it.dir.absolutePath }
            .map { if (it.kind == StorageRoot.Kind.INTERNAL) it.copy(label = "内部ストレージ") else it }
            .sortedBy { it.kind.ordinal }
    }

    private fun kindOf(primary: Boolean, removable: Boolean, desc: String): StorageRoot.Kind = when {
        primary && !removable -> StorageRoot.Kind.INTERNAL
        desc.contains("USB", ignoreCase = true) -> StorageRoot.Kind.USB
        else -> StorageRoot.Kind.SD_CARD
    }

    /** 実ファイルのブラウズに必要な権限があるか */
    fun hasFileAccess(): Boolean = when {
        Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager() -> true
        Build.VERSION.SDK_INT >= 33 ->
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED
        else ->
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }

    /** 「全ファイルへのアクセス」(.lrc やあらゆるフォルダが見える)が許可されているか */
    fun hasAllFilesAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else hasFileAccess()

    // ------------------------------------------------------------------ 一覧

    /** フォルダの中身(フォルダ → 音楽ファイルの順。他のファイルは隠す)。読めなければ null */
    suspend fun list(place: Place): List<BrowserEntry>? = withContext(Dispatchers.IO) {
        when (place) {
            is Place.Dir -> listDir(place)
            is Place.Tree -> runCatching { listTree(place) }.getOrNull()
        }
    }

    private fun listDir(place: Place.Dir): List<BrowserEntry>? {
        val files = place.file.listFiles() ?: return null
        val lrc = HashMap<String, File>()
        files.filter { it.isFile && it.name.endsWith(".lrc", true) }
            .forEach { lrc[it.nameWithoutExtension.lowercase()] = it }

        val dirs = files.filter { it.isDirectory && !it.name.startsWith(".") }
            .sortedWith(compareBy(NaturalOrder) { it.name })
            .map { BrowserEntry(it.name, true, place = Place.Dir(it, place.root)) }

        val audio = files.filter { it.isFile && Formats.isAudio(it.name) }
            .sortedWith(compareBy(NaturalOrder) { it.name })
            .map {
                BrowserEntry(
                    name = it.name, isDir = false,
                    uri = Uri.fromFile(it), path = it.absolutePath,
                    lrc = lrc[it.nameWithoutExtension.lowercase()]?.let(Uri::fromFile),
                )
            }
        return dirs + audio
    }

    private fun listTree(place: Place.Tree): List<BrowserEntry> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(place.tree, place.docId)
        val proj = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        data class Row(val id: String, val name: String, val isDir: Boolean)
        val rows = ArrayList<Row>()
        ctx.contentResolver.query(children, proj, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1)
                if (name != null) {
                    rows += Row(c.getString(0), name, c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR)
                }
            }
        }
        val lrc = rows.filter { !it.isDir && it.name.endsWith(".lrc", true) }
            .associate { it.name.substringBeforeLast('.').lowercase() to it.id }

        val dirs = rows.filter { it.isDir && !it.name.startsWith(".") }
            .sortedWith(compareBy(NaturalOrder) { it.name })
            .map { BrowserEntry(it.name, true, place = Place.Tree(place.tree, it.id, it.name, place.rootLabel, place)) }

        val audio = rows.filter { !it.isDir && Formats.isAudio(it.name) }
            .sortedWith(compareBy(NaturalOrder) { it.name })
            .map {
                BrowserEntry(
                    name = it.name, isDir = false,
                    uri = DocumentsContract.buildDocumentUriUsingTree(place.tree, it.id),
                    lrc = lrc[it.name.substringBeforeLast('.').lowercase()]
                        ?.let { id -> DocumentsContract.buildDocumentUriUsingTree(place.tree, id) },
                )
            }
        return dirs + audio
    }

    /** SAFで許可済みのフォルダをブラウザーの入口として返す */
    fun treeRoot(tree: Uri): Place.Tree {
        val docId = DocumentsContract.getTreeDocumentId(tree)
        // docId は "primary:Music/J-POP" や "1234-ABCD:Music" の形式
        val vol = docId.substringBefore(':')
        val label = if (vol == "primary") "内部ストレージ" else "SDカード/USB ($vol)"
        val name = docId.substringAfter(':').substringAfterLast('/').ifEmpty { label }
        return Place.Tree(tree, docId, name, label)
    }

    // ------------------------------------------------------------------ フォルダ再生用に曲を集める

    /**
     * フォルダ内の曲を集めて Song にする。
     * @param recursive サブフォルダも含める
     * @param onProgress (読み込み済み数, 全体数)
     */
    suspend fun collectSongs(
        place: Place,
        recursive: Boolean,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): List<Song> = withContext(Dispatchers.IO) {
        val files = ArrayList<BrowserEntry>()
        val queue = ArrayDeque<Place>()
        queue.add(place)
        while (queue.isNotEmpty()) {
            val p = queue.removeFirst()
            val entries = list(p) ?: continue
            entries.filter { !it.isDir }.forEach { files += it }
            if (recursive) entries.filter { it.isDir }.mapNotNull { it.place }.forEach { queue.add(it) }
        }
        entriesToSongs(files, onProgress)
    }

    /** ブラウザーの項目を Song に変換(タグ読み込みは並列) */
    suspend fun entriesToSongs(
        entries: List<BrowserEntry>,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): List<Song> = coroutineScope {
        val total = entries.size
        val done = AtomicInteger(0)
        val gate = Semaphore(6)
        val songs = entries.map { e ->
            async(Dispatchers.IO) {
                gate.withPermit {
                    val uri = e.uri ?: return@withPermit null
                    val s = library.find(uri.toString())?.let { if (e.lrc != null) it.copy(siblingLrc = e.lrc) else it }
                        ?: library.readSingle(uri, Song.Source.FOLDER, knownName = e.name, path = e.path, siblingLrc = e.lrc)
                    onProgress(done.incrementAndGet(), total)
                    s
                }
            }
        }.awaitAll().filterNotNull()
        library.register(songs)
        songs
    }
}

/** "2.mp3" が "10.mp3" より前に来るような自然順ソート */
object NaturalOrder : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var i = 0; var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]; val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                val si = i; val sj = j
                while (i < a.length && a[i].isDigit()) i++
                while (j < b.length && b[j].isDigit()) j++
                val na = a.substring(si, i).trimStart('0')
                val nb = b.substring(sj, j).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val c = na.compareTo(nb)
                if (c != 0) return c
            } else {
                val c = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (c != 0) return c
                i++; j++
            }
        }
        return (a.length - i) - (b.length - j)
    }
}
