package com.manjulkadyan.unblend

import android.content.Context
import android.net.ConnectivityManager
import androidx.annotation.StringRes
import com.manjulkadyan.unblend.monetize.RemoteFlags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** One file of an [AiModel]. A changed file needs a new [name]. */
class ModelFile(val name: String, val url: String, val bytes: Long, val sha256: String)

/**
 * The AI models the app downloads when a tool first needs them. They are data files only: the app
 * never downloads code. A model can have several files, which download as one.
 */
enum class AiModel(
    /** Shown when the app offers the download. [body] gets the size. */
    @StringRes val title: Int,
    @StringRes val body: Int,
    val files: List<ModelFile>,
) {
    /** LaMa (big-lama, Apache 2.0): redraws what was behind an erased area. */
    FILL(
        R.string.ai_fill_title, R.string.ai_fill_body,
        listOf(
            ModelFile(
                "big_lama_gpu_fp16.tflite",
                "https://huggingface.co/AtlasPilotPuppy1/big-lama-gpu-litert/resolve/" +
                    "ba8c6d1ba4642aab8b475a20f4ed7b9e89c7bb90/big_lama_gpu_fp16.tflite",
                104_462_288,
                "0c53e57d59e983ac496e2e88dcecb6eaec089ef9399906c0e5e4a7f7d38f0c77",
            ),
        ),
    ),

    /**
     * Finds the object under a tap: SAM 2.1 (Apache 2.0) in two files, and MagicTouch (Apache 2.0),
     * which helps to choose between a part and the whole. [ObjectModels] relies on the order.
     */
    OBJECTS(
        R.string.objects_title, R.string.objects_body,
        listOf(
            ModelFile(
                "sam2_tiny_image_encoder_v2_fp16.tflite",
                "https://huggingface.co/litert-community/SAM2.1-Hiera-Tiny-Image-Encoder/resolve/" +
                    "de214b9bd26083ca281edfaeb243736fc877193f/sam2_tiny_image_encoder_v2_fp16.tflite",
                80_278_528,
                "9f87693052c7c9bee2271f86d947420d7409ef0c2bec36c1885335afab90f6be",
            ),
            ModelFile(
                "sam2_tiny_mask_decoder_v2_fp16.tflite",
                "https://huggingface.co/litert-community/SAM2.1-Hiera-Tiny-Mask-Decoder/resolve/" +
                    "49f03423f0c4c88659005ad023f165d69062514d/sam2_tiny_mask_decoder_v2_fp16.tflite",
                16_968_160,
                "80d668b19156c548f31a8c8eb3cc1da2127de36e24e96ef923467a1e54c99e76",
            ),
            ModelFile(
                "magic_touch_v1.tflite",
                "https://storage.googleapis.com/mediapipe-models/interactive_segmenter/magic_touch/float32/1/magic_touch.tflite",
                6_227_884,
                "e24338a717c1b7ad8d159666677ef400babb7f33b8ad60c4d96db4ecf694cd25",
            ),
        ),
    );

    val bytes: Long get() = files.sumOf { it.bytes }
}

/** Downloads, checks, finds and deletes [AiModel] files. No photo or personal data is sent. */
class ModelStore(private val context: Context) {

    class NoSpaceException : IOException("Not enough free space")

    // Not in backups: they would fill the person's backup space, and can be downloaded again.
    private val dir get() = File(context.noBackupFilesDir, "models")
    private val locks = AiModel.entries.associateWith { Mutex() }

    /** The checked files in the order of [AiModel.files], or null when not all are downloaded. */
    fun files(model: AiModel): List<File>? = model.files.map { stored(it) ?: return null }

    private fun stored(f: ModelFile): File? = File(dir, f.name).takeIf { it.length() == f.bytes }

    /** Space taken by everything downloaded, unfinished downloads included. */
    fun usedBytes(): Long = dir.listFiles().orEmpty().sumOf { it.length() }

    private fun missingBytes(f: ModelFile): Long =
        if (stored(f) != null) 0 else (f.bytes - part(f).length()).coerceAtLeast(0)

    /** True on a connection that may cost money, such as mobile data. */
    fun onMeteredNetwork(): Boolean =
        context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: true

    fun deleteAll() {
        dir.listFiles()?.forEach { it.delete() }
    }

    /**
     * Returns the files, downloading what is missing. A stopped download continues where it ended.
     * [onProgress] gets the share done of all files together, 0 to 1. Throws an [IOException]
     * when it fails.
     */
    suspend fun download(model: AiModel, onProgress: (Float) -> Unit = {}): List<File> = withContext(Dispatchers.IO) {
        locks.getValue(model).withLock {
            dir.mkdirs()
            val missing = model.files.sumOf { missingBytes(it) }
            if (missing > 0 && dir.usableSpace < missing + SPARE_BYTES) throw NoSpaceException()
            var before = 0L
            model.files.map { f ->
                val file = stored(f) ?: downloadFile(f) { done -> onProgress((before + done).toFloat() / model.bytes) }
                before += f.bytes
                file
            }
        }
    }

    private suspend fun downloadFile(f: ModelFile, onBytes: (Long) -> Unit): File {
        // The mirror first, if one is set, so a source can be replaced without an app update.
        val urls = listOfNotNull(RemoteFlags.modelMirror?.let { "$it/${f.name}" }, f.url)
        val failures = ArrayList<IOException>()
        for (url in urls) {
            try {
                fetch(f, URL(url), onBytes)
                return finish(f)
            } catch (e: IOException) {
                failures += e
            }
        }
        throw failures.last()
    }

    private suspend fun fetch(f: ModelFile, url: URL, onBytes: (Long) -> Unit) {
        val part = part(f)
        if (part.length() > f.bytes) part.delete()
        val have = part.length()
        if (have == f.bytes) return
        val c = url.openConnection() as HttpURLConnection
        try {
            c.connectTimeout = TIMEOUT_MS
            c.readTimeout = TIMEOUT_MS
            c.setRequestProperty("Accept-Encoding", "identity")
            if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
            val start = when (val code = c.responseCode) {
                HttpURLConnection.HTTP_PARTIAL -> have
                HttpURLConnection.HTTP_OK -> 0L
                else -> throw IOException("Server answered $code")
            }
            RandomAccessFile(part, "rw").use { out ->
                out.setLength(start)
                out.seek(start)
                var done = start
                var shown = -1
                val buffer = ByteArray(64 * 1024)
                c.inputStream.use { input ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        done += n
                        if (done > f.bytes) throw IOException("File is larger than expected")
                        out.write(buffer, 0, n)
                        val percent = (done * 100 / f.bytes).toInt()
                        if (percent != shown) {
                            shown = percent
                            onBytes(done)
                        }
                    }
                }
                if (done != f.bytes) throw IOException("Connection ended early")
            }
        } finally {
            c.disconnect()
        }
    }

    /** Checks the finished download, and only then gives it its real name. */
    private fun finish(f: ModelFile): File {
        val part = part(f)
        val digest = MessageDigest.getInstance("SHA-256")
        part.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        if (sha != f.sha256) {
            part.delete()
            throw IOException("File is damaged")
        }
        val file = File(dir, f.name)
        if (!part.renameTo(file)) throw IOException("Could not store the file")
        return file
    }

    private fun part(f: ModelFile) = File(dir, "${f.name}.part")

    private companion object {
        const val TIMEOUT_MS = 20_000
        /** Left free, so the download does not fill the phone. */
        const val SPARE_BYTES = 100L * 1024 * 1024
    }
}
