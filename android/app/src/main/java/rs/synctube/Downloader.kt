// Offline audio downloads (single songs and entire playlists) into Music/SyncTube,
// with zero ads and native MediaStore integration (no storage permissions needed on Android 10+).
package rs.synctube

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit

data class DownloadItem(
    val youtubeId: String,
    val title: String,
    val channel: String? = null,
)

enum class DownloadStage {
    RESOLVING,
    DOWNLOADING,
    DONE,
}

data class DownloadView(
    val active: Boolean,
    val label: String,
    val currentSong: String?,
    val stage: DownloadStage,
    val done: Int,
    val total: Int,
    val failed: Int,
    val skipped: Int,
    val fileProgress: Float?,
    val folderHint: String,
    val summary: String? = null,
    val hadError: Boolean = false,
)

class AudioDownloader(
    private val ctx: Context,
    baseHttp: OkHttpClient,
    private val resolver: Resolver,
) {
    private val http = baseHttp.newBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    /**
     * Downloads one track into `Music/SyncTube/` (or `Music/SyncTube/<playlistFolder>/`).
     * Returns `true` if newly downloaded, `false` if skipped because it already existed in the playlist.
     */
    suspend fun downloadOne(
        item: DownloadItem,
        playlistFolder: String?,
        playlistPos: Pair<Int, Int>?,
        onProgress: (DownloadStage, Float?) -> Unit,
    ): Boolean = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        onProgress(DownloadStage.RESOLVING, null)
        var stream = resolver.downloadStream(item.youtubeId)
        val fileName = trackFileName(playlistPos, item.title, stream.extension)
        val safeSub = playlistFolder?.takeIf { it.isNotBlank() }?.let { sanitizeFileName(it) }

        if (playlistPos != null && alreadyExists(fileName, safeSub)) {
            onProgress(DownloadStage.DONE, 1f)
            return@withContext false
        }

        try {
            saveStream(stream, item, fileName, safeSub, onProgress)
        } catch (e: HttpStatusException) {
            if (e.code == 403 || e.code == 410) {
                resolver.invalidate(item.youtubeId)
                stream = resolver.downloadStream(item.youtubeId)
                val retryName = trackFileName(playlistPos, item.title, stream.extension)
                saveStream(stream, item, retryName, safeSub, onProgress)
            } else {
                throw e
            }
        }
        onProgress(DownloadStage.DONE, 1f)
        true
    }

    private suspend fun saveStream(
        stream: DownloadStream,
        item: DownloadItem,
        fileName: String,
        subFolder: String?,
        onProgress: (DownloadStage, Float?) -> Unit,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relPath = buildString {
                append(Environment.DIRECTORY_MUSIC)
                append("/SyncTube/")
                if (!subFolder.isNullOrEmpty()) {
                    append(subFolder)
                    append('/')
                }
            }
            val cr = ctx.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Audio.Media.MIME_TYPE, stream.mimeType)
                put(MediaStore.Audio.Media.RELATIVE_PATH, relPath)
                put(MediaStore.Audio.Media.TITLE, item.title)
                item.channel?.takeIf { it.isNotBlank() }?.let {
                    put(MediaStore.Audio.Media.ARTIST, it)
                }
                put(MediaStore.Audio.Media.IS_MUSIC, 1)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val uri: Uri = cr.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
                ?: throw IOException("Ne mogu da kreiram fajl u Muzici.")
            try {
                cr.openOutputStream(uri)?.use { out ->
                    streamChunked(stream.url, out, onProgress)
                } ?: throw IOException("Ne mogu da otvorim fajl za upis.")
                val ready = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
                cr.update(uri, ready, null, null)
            } catch (t: Throwable) {
                runCatching { cr.delete(uri, null, null) }
                throw t
            }
        } else {
            val dir = legacyMusicDir(subFolder)
            val part = File(dir, ".synctube-${item.youtubeId}.part")
            val dest = File(dir, fileName)
            try {
                FileOutputStream(part).use { out ->
                    streamChunked(stream.url, out, onProgress)
                }
                if (dest.exists()) dest.delete()
                if (!part.renameTo(dest)) {
                    part.copyTo(dest, overwrite = true)
                    part.delete()
                }
                runCatching {
                    MediaScannerConnection.scanFile(ctx, arrayOf(dest.absolutePath), arrayOf(stream.mimeType), null)
                }
            } catch (t: Throwable) {
                runCatching { part.delete() }
                throw t
            }
        }
    }

    private fun alreadyExists(fileName: String, subFolder: String?): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relPath = buildString {
                append(Environment.DIRECTORY_MUSIC)
                append("/SyncTube/")
                if (!subFolder.isNullOrEmpty()) {
                    append(subFolder)
                    append('/')
                }
            }
            val sel = "${MediaStore.Audio.Media.DISPLAY_NAME} = ? AND ${MediaStore.Audio.Media.RELATIVE_PATH} = ? AND ${MediaStore.Audio.Media.SIZE} > 0"
            runCatching {
                ctx.contentResolver.query(
                    MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                    arrayOf(MediaStore.Audio.Media._ID),
                    sel,
                    arrayOf(fileName, relPath),
                    null,
                )?.use { it.moveToFirst() } ?: false
            }.getOrDefault(false)
        } else {
            val dir = legacyMusicDir(subFolder)
            val f = File(dir, fileName)
            f.isFile && f.length() > 0L
        }
    }

    @Suppress("DEPRECATION")
    private fun legacyMusicDir(subFolder: String?): File {
        val publicBase = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "SyncTube")
        val targetPublic = if (!subFolder.isNullOrEmpty()) File(publicBase, subFolder) else publicBase
        if ((targetPublic.exists() || targetPublic.mkdirs()) && targetPublic.canWrite()) {
            return targetPublic
        }
        val appBase = File(ctx.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: ctx.filesDir, "SyncTube")
        val targetApp = if (!subFolder.isNullOrEmpty()) File(appBase, subFolder) else appBase
        targetApp.mkdirs()
        return targetApp
    }

    private class HttpStatusException(val code: Int) : IOException("HTTP $code")

    private suspend fun streamChunked(
        url: String,
        out: OutputStream,
        onProgress: (DownloadStage, Float?) -> Unit,
    ) {
        val headers = Resolver.streamHeaders(url)
        var done = 0L
        var total: Long? = null
        var lastReport = 0L
        val buf = ByteArray(64 * 1024)
        onProgress(DownloadStage.DOWNLOADING, null)

        var continueLoop = true
        while (continueLoop) {
            currentCoroutineContext().ensureActive()
            val end = done + CHUNK_BYTES - 1L
            val rb = Request.Builder()
                .url(url)
                .header("Range", "bytes=$done-$end")
            for ((k, v) in headers) rb.header(k, v)

            http.newCall(rb.build()).execute().use { resp ->
                if (!resp.isSuccessful) throw HttpStatusException(resp.code)
                val body = resp.body ?: throw IOException("prazan odgovor")
                val partial = resp.code == 206
                total = if (partial) {
                    parseContentRangeTotal(resp.header("Content-Range")) ?: total
                } else {
                    body.contentLength().takeIf { it > 0L }
                }
                if (total != null && total!! > MAX_FILE_BYTES) {
                    throw IOException("fajl je prevelik")
                }
                var got = 0L
                body.byteStream().use { input ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        got += n
                        done += n
                        if (done > MAX_FILE_BYTES) throw IOException("fajl je prevelik")
                        if (done - lastReport >= 128 * 1024L) {
                            lastReport = done
                            val frac = total?.takeIf { it > 0L }?.let { (done.toFloat() / it).coerceIn(0f, 1f) }
                            onProgress(DownloadStage.DOWNLOADING, frac)
                        }
                    }
                }
                val frac = total?.takeIf { it > 0L }?.let { (done.toFloat() / it).coerceIn(0f, 1f) }
                onProgress(DownloadStage.DOWNLOADING, frac)

                val finished = when {
                    total != null -> done >= total!!
                    else -> !partial || got < CHUNK_BYTES
                }
                if (!partial || finished) {
                    continueLoop = false
                } else if (got == 0L) {
                    throw IOException("prazan odgovor")
                }
            }
        }
        if (done == 0L || (total != null && done < total!!)) {
            throw IOException("nepotpuno preuzimanje")
        }
        out.flush()
    }

    companion object {
        private const val CHUNK_BYTES = 1024L * 1024L
        private const val MAX_FILE_BYTES = 500L * 1024L * 1024L

        fun folderHint(playlistName: String?): String =
            if (playlistName.isNullOrBlank()) {
                "Music/SyncTube"
            } else {
                "Music/SyncTube/${sanitizeFileName(playlistName)}"
            }

        fun sanitizeFileName(raw: String): String {
            val out = StringBuilder(raw.length)
            var lastSpace = true
            for (ch in raw) {
                val bad = ch.isISOControl() || ch in "<>:\"/\\|?*"
                if (bad || ch.isWhitespace()) {
                    if (!lastSpace) {
                        out.append(' ')
                        lastSpace = true
                    }
                } else {
                    out.append(ch)
                    lastSpace = false
                }
            }
            var clean = out.toString().trim { it.isWhitespace() || it == '.' }
            if (clean.codePointCount(0, clean.length) > 120) {
                clean = clean.substring(0, clean.offsetByCodePoints(0, 120))
                    .trimEnd { it.isWhitespace() || it == '.' }
            }
            return clean.ifEmpty { "pesma" }
        }

        fun trackFileName(playlistPos: Pair<Int, Int>?, title: String, ext: String): String {
            val clean = sanitizeFileName(title)
            return if (playlistPos != null) {
                val (idx, total) = playlistPos
                val width = if (total >= 100) 3 else 2
                "%0${width}d - %s.%s".format(idx + 1, clean, ext)
            } else {
                "$clean.$ext"
            }
        }

        internal fun parseContentRangeTotal(header: String?): Long? =
            header?.substringAfterLast('/')?.trim()?.toLongOrNull()
    }
}
