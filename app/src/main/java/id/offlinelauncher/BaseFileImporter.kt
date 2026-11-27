package id.offlinelauncher

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

data class SourceFile(val docId: String, val relPath: String, val size: Long)

data class ScanResult(
    val files: List<SourceFile>,
    val totalBytes: Long,
    val countByExt: Map<String, Int>,
)

data class ImportProgress(
    val doneBytes: Long,
    val totalBytes: Long,
    val doneFiles: Int,
    val totalFiles: Int,
    val current: String,
)

sealed interface ScanOutcome {
    data class Ok(val result: ScanResult) : ScanOutcome
    data class Invalid(val reason: String) : ScanOutcome
}

/**
 * Impor "base files" dari folder instalasi Counter-Strike Nexon milik pemain
 * (disalin dari PC/Steam ke HP, lalu dipilih lewat tombol "Pilih Folder").
 *
 * - Memakai Storage Access Framework (SAF): tidak butuh izin storage di Android 12+.
 * - Hanya menyalin format data (lihat ALLOWED_EXT). .exe/.dll/launcher sengaja diabaikan.
 * - Tidak ada aset Nexon/Valve di dalam APK dan tidak ada yang diunduh dari internet.
 * - Aset yang dikemas/dienkripsi khusus tidak dibaca (tidak ada upaya membuka proteksi).
 *
 * Tujuan salin: folder khusus aplikasi (getExternalFilesDir). Karena scoped storage
 * Android 11+, aplikasi LAIN tidak bisa membacanya, jadi engine harus berada di APK yang
 * sama dengan launcher ini. Kalau engine tetap APK terpisah, ubah [baseDir] ke
 * penyimpanan bersama (mis. /sdcard/xash) dan minta izin "Akses semua file".
 */
object BaseFileImporter {

    /** Ekstensi yang disalin. Sesuaikan setelah melihat isi folder instalasimu. */
    private val ALLOWED_EXT =
        setOf("mdl", "spr", "wav", "mp3", "bsp", "wad", "tga", "bmp", "txt", "res")

    private const val PREFS = "base_files"
    private const val KEY_FILES = "files"
    private const val KEY_BYTES = "bytes"

    private data class Child(
        val docId: String,
        val name: String,
        val isDir: Boolean,
        val size: Long,
    )

    /** Lokasi salinan aset di dalam penyimpanan aplikasi. */
    fun baseDir(context: Context): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, "base/nexon")

    /** (jumlah file, total byte) bila sudah pernah diimpor; selain itu null. */
    fun status(context: Context): Pair<Int, Long>? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val n = p.getInt(KEY_FILES, 0)
        return if (n > 0 && baseDir(context).isDirectory) n to p.getLong(KEY_BYTES, 0L) else null
    }

    fun clear(context: Context) {
        baseDir(context).deleteRecursively()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }

    fun fmt(bytes: Long): String = when {
        bytes >= (1L shl 30) -> "%.1f GB".format(bytes / (1L shl 30).toDouble())
        bytes >= (1L shl 20) -> "%.0f MB".format(bytes / (1L shl 20).toDouble())
        else -> "$bytes B"
    }

    /**
     * Tahap 1: telusuri folder yang dipilih dan kumpulkan file data yang boleh disalin.
     * Folder dianggap valid bila ada model (.mdl), suara (.wav/.mp3), dan map (.bsp).
     */
    suspend fun scan(context: Context, treeUri: Uri): ScanOutcome = withContext(Dispatchers.IO) {
        val cr = context.contentResolver
        val files = ArrayList<SourceFile>()
        val counts = HashMap<String, Int>()
        var total = 0L

        suspend fun walk(docId: String, rel: String) {
            currentCoroutineContext().ensureActive()
            for (c in listChildren(cr, treeUri, docId)) {
                val childRel = if (rel.isEmpty()) c.name else "$rel/${c.name}"
                if (c.isDir) {
                    walk(c.docId, childRel)
                } else {
                    val ext = c.name.substringAfterLast('.', "").lowercase()
                    if (ext in ALLOWED_EXT) {
                        files += SourceFile(c.docId, childRel, c.size)
                        counts[ext] = (counts[ext] ?: 0) + 1
                        total += maxOf(c.size, 0L)
                    }
                }
            }
        }

        walk(DocumentsContract.getTreeDocumentId(treeUri), "")

        val models = counts["mdl"] ?: 0
        val sounds = (counts["wav"] ?: 0) + (counts["mp3"] ?: 0)
        val maps = counts["bsp"] ?: 0
        if (models == 0 || sounds == 0 || maps == 0) {
            return@withContext ScanOutcome.Invalid(
                "Tidak ditemukan model (.mdl), suara (.wav/.mp3), dan map (.bsp) yang bisa dibaca " +
                    "(model: $models, suara: $sounds, map: $maps). Pastikan folder yang dipilih " +
                    "adalah instalasi Counter-Strike Nexon hasil salinan dari PC. Aset yang " +
                    "dikemas atau dienkripsi khusus tidak didukung."
            )
        }
        ScanOutcome.Ok(ScanResult(files, total, counts))
    }

    /**
     * Tahap 2: salin file hasil [scan] ke [baseDir] sambil melapor progress.
     * Bisa dibatalkan (cancel coroutine) dan dilanjutkan: file yang ukurannya sudah sama dilewati.
     */
    suspend fun importFiles(
        context: Context,
        treeUri: Uri,
        scan: ScanResult,
        onProgress: (ImportProgress) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val cr = context.contentResolver
        val root = baseDir(context).also { it.mkdirs() }
        val rootPath = root.canonicalPath + File.separator

        val free = StatFs(root.path).availableBytes
        check(free > scan.totalBytes + 64L * 1024 * 1024) {
            "Ruang penyimpanan kurang: butuh ${fmt(scan.totalBytes)}, tersedia ${fmt(free)}."
        }

        var doneBytes = 0L
        var doneFiles = 0
        var lastReport = 0L
        val buf = ByteArray(256 * 1024)

        fun report(current: String, force: Boolean = false) {
            val now = System.nanoTime()
            if (force || now - lastReport > 150_000_000L) {
                lastReport = now
                onProgress(
                    ImportProgress(doneBytes, scan.totalBytes, doneFiles, scan.files.size, current)
                )
            }
        }

        for (f in scan.files) {
            ensureActive()
            val dest = File(root, f.relPath)
            // Jaga-jaga: tolak path yang keluar dari folder tujuan.
            if (!dest.canonicalPath.startsWith(rootPath)) continue

            if (f.size > 0 && dest.isFile && dest.length() == f.size) {
                doneBytes += f.size
                doneFiles++
                report(f.relPath)
                continue
            }

            dest.parentFile?.mkdirs()
            val tmp = File(dest.path + ".part")
            val src = DocumentsContract.buildDocumentUriUsingTree(treeUri, f.docId)
            val input = cr.openInputStream(src) ?: error("Tidak bisa membuka ${f.relPath}")
            input.use { ins ->
                tmp.outputStream().buffered(buf.size).use { out ->
                    while (true) {
                        ensureActive()
                        val n = ins.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        doneBytes += n
                        report(f.relPath)
                    }
                }
            }
            if (dest.exists()) dest.delete()
            check(tmp.renameTo(dest)) { "Gagal menyimpan ${f.relPath}" }
            doneFiles++
        }

        report("selesai", force = true)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_FILES, doneFiles)
            .putLong(KEY_BYTES, doneBytes)
            .apply()
    }

    /** Daftar isi satu folder lewat query langsung ke provider (jauh lebih cepat dari DocumentFile). */
    private fun listChildren(cr: ContentResolver, treeUri: Uri, parentDocId: String): List<Child> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val out = ArrayList<Child>()
        cr.query(uri, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                out += Child(
                    docId = c.getString(0),
                    name = name,
                    isDir = c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR,
                    size = if (c.isNull(3)) 0L else c.getLong(3),
                )
            }
        }
        return out
    }
}
