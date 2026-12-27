package com.jarvis.assistant.wake

import android.content.Context
import org.vosk.Model
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Wake model is NOT bundled (keeps APK light). On first launch the small
 * English Vosk model (~40 MB zip) downloads once into filesDir and is reused
 * offline afterwards. An already-unpacked model from an older install is reused.
 *
 * Safety: download size cap, zip-slip canonical-path check, zip-bomb limits
 * (entry count, per-entry and total uncompressed size), structural check of
 * required model files, and cooperative cancellation so stopping wake
 * listening never blocks behind a download. No published SHA-256 for this
 * model zip is known in the codebase, so no checksum is invented here; if a
 * verified hash becomes available, compare it in downloadAndUnpack before
 * unpacking.
 */
object VoskModelLoader {
    private const val DEST_MODEL_DIR = "vosk-model-en-us"
    private const val MARKER_FILE = ".unpacked_v1"
    const val MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"

    private const val MAX_ZIP_BYTES = 120L * 1024 * 1024
    private const val MAX_ENTRIES = 2_000
    private const val MAX_ENTRY_BYTES = 200L * 1024 * 1024
    private const val MAX_TOTAL_UNPACKED_BYTES = 400L * 1024 * 1024

    @Volatile private var cachedModel: Model? = null
    @Volatile var downloadProgress: Int = -1; private set

    fun isModelReady(context: Context): Boolean {
        val dest = File(context.applicationContext.filesDir, DEST_MODEL_DIR)
        return File(dest, MARKER_FILE).exists() && File(dest, "am/final.mdl").exists()
    }

    fun loadOrGet(
        context: Context,
        onStatus: (String) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): Model {
        cachedModel?.let { return it }
        synchronized(this) {
            cachedModel?.let { return it }
            val app = context.applicationContext
            val destDir = File(app.filesDir, DEST_MODEL_DIR)
            if (!isModelReady(app)) {
                downloadAndUnpack(app, destDir, onStatus, isCancelled)
            }
            if (isCancelled()) throw IOException("wake model load cancelled")
            onStatus("wake model ready")
            val model = Model(destDir.absolutePath)
            cachedModel = model
            return model
        }
    }

    /** Warm preload: load model into memory early if already downloaded. */
    fun preloadIfReady(context: Context) {
        if (cachedModel == null && isModelReady(context)) {
            Thread({ runCatching { loadOrGet(context) } }, "JarvisWarmPreload").start()
        }
    }

    private fun downloadAndUnpack(
        context: Context,
        destDir: File,
        onStatus: (String) -> Unit,
        isCancelled: () -> Boolean
    ) {
        val tmpZip = File(context.cacheDir, "vosk-model.zip.part")
        val tmpDir = File(context.filesDir, "$DEST_MODEL_DIR.tmp")
        try {
            tmpDir.deleteRecursively(); tmpDir.mkdirs()
            onStatus("downloading wake model 0%")
            val conn = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20000; readTimeout = 60000; instanceFollowRedirects = true
            }
            try {
                if (conn.responseCode !in 200..299) {
                    throw IOException("model download HTTP ${conn.responseCode}")
                }
                val total = conn.contentLengthLong
                if (total > MAX_ZIP_BYTES) throw IOException("model download too large")
                var done = 0L; var lastPct = -1
                conn.inputStream.use { input ->
                    tmpZip.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            if (isCancelled()) throw IOException("wake model load cancelled")
                            val n = input.read(buf); if (n <= 0) break
                            done += n
                            if (done > MAX_ZIP_BYTES) throw IOException("model download too large")
                            out.write(buf, 0, n)
                            if (total > 0) {
                                val pct = (done * 100 / total).toInt()
                                downloadProgress = pct
                                if (pct != lastPct && pct % 5 == 0) {
                                    lastPct = pct; onStatus("downloading wake model $pct%")
                                }
                            }
                        }
                    }
                }
            } finally { conn.disconnect() }
            if (tmpZip.length() < 1_000_000) throw IOException("model download too small")
            onStatus("unpacking wake model")
            unpackZip(tmpZip, tmpDir, isCancelled)
            if (!File(tmpDir, "am/final.mdl").exists() || !File(tmpDir, "graph/HCLr.fst").exists()) {
                throw IOException("model unpack incomplete")
            }
            File(tmpDir, MARKER_FILE).createNewFile()
            destDir.deleteRecursively()
            if (!tmpDir.renameTo(destDir)) {
                tmpDir.copyRecursively(destDir, overwrite = true); tmpDir.deleteRecursively()
            }
            downloadProgress = 100
        } catch (e: Throwable) {
            downloadProgress = -1
            tmpDir.deleteRecursively()
            throw e
        } finally {
            tmpZip.delete()
        }
    }

    private fun unpackZip(tmpZip: File, tmpDir: File, isCancelled: () -> Boolean) {
        val canonTmp = tmpDir.canonicalPath
        var entries = 0
        var totalBytes = 0L
        ZipInputStream(tmpZip.inputStream().buffered()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (isCancelled()) throw IOException("wake model load cancelled")
                if (++entries > MAX_ENTRIES) throw IOException("model zip too many entries")
                // Strip the single top folder (vosk-model-small-en-us-0.15/)
                val rel = entry.name.substringAfter('/', "")
                if (rel.isNotBlank()) {
                    val outFile = File(tmpDir, rel)
                    // Zip-slip: canonical target must stay inside tmpDir.
                    // Separator suffix stops prefix tricks (dir vs dir2).
                    val canonOut = outFile.canonicalPath
                    if (canonOut != canonTmp && !canonOut.startsWith(canonTmp + File.separator)) {
                        throw IOException("bad zip entry")
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        var entryBytes = 0L
                        outFile.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = zip.read(buf); if (n <= 0) break
                                entryBytes += n; totalBytes += n
                                if (entryBytes > MAX_ENTRY_BYTES ||
                                    totalBytes > MAX_TOTAL_UNPACKED_BYTES
                                ) throw IOException("model zip too large unpacked")
                                out.write(buf, 0, n)
                            }
                        }
                    }
                }
                zip.closeEntry(); entry = zip.nextEntry
            }
        }
    }
}
