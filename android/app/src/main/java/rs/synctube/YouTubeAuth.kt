// YouTube account authentication via WebView cookies + Innertube SAPISIDHASH.
// Unlocks 18+ tracks and YouTube Premium high-bitrate audio (itag 141 / 774) on Android,
// with seamless fallback to NewPipeExtractor whenever needed.
package rs.synctube

import android.util.Log
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class YouTubeCredentials(
    val cookie: String,
    val sapisid: String,
    val visitorData: String? = null,
    val accountName: String? = null,
)

data class AuthCheckResult(
    val accountName: String?,
    val premium: Boolean?,
)

object YouTubeAuth {
    private const val TAG = "SyncTubeAuth"
    const val LOGIN_URL =
        "https://accounts.google.com/ServiceLogin?service=youtube&passive=true&continue=https%3A%2F%2Fmusic.youtube.com%2F"
    const val MUSIC_ORIGIN = "https://music.youtube.com"
    const val YT_ORIGIN = "https://www.youtube.com"

    private val LOGIN_MARKERS = setOf("LOGIN_INFO", "SID", "__Secure-3PSID", "__Secure-1PSID")
    private val SAPISID_KEYS = listOf("SAPISID", "__Secure-3PAPISID", "__Secure-1PAPISID")

    /** Parses a standard HTTP `Cookie` header string (`a=1; b=2`) into key-value pairs. */
    fun parseCookies(raw: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        raw.split(';').forEach { part ->
            val idx = part.indexOf('=')
            if (idx > 0) {
                val k = part.substring(0, idx).trim()
                val v = part.substring(idx + 1).trim()
                if (k.isNotEmpty() && v.isNotEmpty()) out[k] = v
            }
        }
        return out
    }

    /**
     * Merges cookies collected from `music.youtube.com` and `youtube.com` and checks
     * whether they represent a signed-in Google/YouTube session.
     */
    fun extractCredentials(
        rawCookie: String,
        visitorData: String? = null,
        accountName: String? = null,
    ): YouTubeCredentials? {
        val map = parseCookies(rawCookie)
        val sapisid = SAPISID_KEYS.firstNotNullOfOrNull { map[it] } ?: return null
        val signedIn = LOGIN_MARKERS.any { it in map }
        if (!signedIn) return null
        val normalized = map.entries.joinToString("; ") { (k, v) -> "$k=$v" }
        return YouTubeCredentials(
            cookie = normalized,
            sapisid = sapisid,
            visitorData = visitorData?.takeIf { it.isNotBlank() },
            accountName = accountName?.takeIf { it.isNotBlank() },
        )
    }

    /**
     * Builds YouTube's `SAPISIDHASH` Authorization header value for Innertube API calls:
     * `SAPISIDHASH <unix_sec>_<sha1("$unix_sec $sapisid $origin")>`.
     */
    fun sapisidHash(
        sapisid: String,
        origin: String = MUSIC_ORIGIN,
        nowSec: Long = System.currentTimeMillis() / 1000L,
    ): String {
        val input = "$nowSec $sapisid $origin"
        val digest = MessageDigest.getInstance("SHA-1").digest(input.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }
        return "SAPISIDHASH ${nowSec}_$hex"
    }

    /** Picks the highest-quality direct-URL audio stream from Innertube `adaptiveFormats`. */
    internal fun pickAdaptiveAudio(
        formats: JsonArray,
        durationMs: Long?,
        preferM4a: Boolean = false,
    ): StreamUrl? {
        data class Candidate(
            val itag: Int,
            val url: String,
            val bitrate: Int,
            val mime: String,
            val original: Boolean,
        )

        val candidates = formats.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val url = obj["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("http") }
                ?: return@mapNotNull null
            val mime = obj["mimeType"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            if (!mime.startsWith("audio/")) return@mapNotNull null
            val itag = obj["itag"]?.jsonPrimitive?.intOrNull ?: 0
            val bitrate = obj["averageBitrate"]?.jsonPrimitive?.intOrNull
                ?: obj["bitrate"]?.jsonPrimitive?.intOrNull
                ?: 0
            val track = obj["audioTrack"] as? JsonObject
            val original = track == null ||
                track["audioIsDefault"]?.jsonPrimitive?.contentOrNull == "true" ||
                track["displayName"]?.jsonPrimitive?.contentOrNull?.contains("original", ignoreCase = true) == true
            Candidate(itag, url, bitrate, mime, original)
        }
        if (candidates.isEmpty()) return null
        val pool = candidates.filter { it.original }.ifEmpty { candidates }
        val picked = if (preferM4a) {
            // For offline files, M4A (AAC) plays natively in every Android player & car stereo.
            pool.firstOrNull { it.itag == 141 }
                ?: pool.filter { it.mime.contains("mp4", ignoreCase = true) || it.mime.contains("mp4a", ignoreCase = true) }
                    .maxByOrNull { it.bitrate }
                ?: pool.firstOrNull { it.itag == 774 }
                ?: pool.filter { it.mime.contains("opus", ignoreCase = true) }.maxByOrNull { it.bitrate }
                ?: pool.maxByOrNull { it.bitrate }
                ?: return null
        } else {
            // Priority: Premium 256k AAC (141) / 256k Opus (774) -> Opus (251) -> highest bitrate.
            pool.firstOrNull { it.itag == 141 }
                ?: pool.firstOrNull { it.itag == 774 }
                ?: pool.filter { it.mime.contains("opus", ignoreCase = true) }.maxByOrNull { it.bitrate }
                ?: pool.maxByOrNull { it.bitrate }
                ?: return null
        }

        val isPremium = picked.itag == 141 || picked.itag == 774
        val codec = when {
            picked.mime.contains("opus", ignoreCase = true) -> "opus"
            picked.mime.contains("mp4a", ignoreCase = true) || picked.mime.contains("mp4", ignoreCase = true) -> "mp4a"
            else -> ""
        }
        val kbps = (picked.bitrate / 1000).takeIf { it > 0 }
        val quality = AudioQuality(
            formatId = picked.itag.toString(),
            codec = codec,
            abrKbps = kbps,
            premium = isPremium,
        )
        return StreamUrl(picked.url, durationMs, quality)
    }
}

class YouTubeAuthClient(base: OkHttpClient) {
    private val http = base.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Verifies the saved cookies by querying YouTube Music's `account_menu`,
     * and probes a universal music track to check whether YouTube Premium audio
     * (itag 141 / 774) is offered.
     */
    fun checkLogin(creds: YouTubeCredentials): Result<AuthCheckResult> = runCatching {
        val body = """
            {
              "context": {
                "client": {
                  "clientName": "WEB_REMIX",
                  "clientVersion": "1.20250101.01.00",
                  "hl": "en",
                  "gl": "US"
                }
              }
            }
        """.trimIndent()
        val resp = postInnertube(
            url = "${YouTubeAuth.MUSIC_ORIGIN}/youtubei/v1/account/account_menu?prettyPrint=false",
            body = body,
            creds = creds,
            origin = YouTubeAuth.MUSIC_ORIGIN,
            userAgent = Resolver.USER_AGENT,
        ) ?: throw IllegalStateException(S.LOGIN_CHECK_FAILED)

        val root = json.parseToJsonElement(resp).jsonObject
        val name = findAccountName(root)
        // If YouTube returned a sign-in prompt instead of an account header, session expired.
        if (name == null && resp.contains("ServiceLogin", ignoreCase = true)) {
            throw IllegalStateException(S.LOGIN_EXPIRED)
        }
        val probe = fetchStream(PROBE_VIDEO_ID, creds)
        val premium = probe?.quality?.premium
        AuthCheckResult(accountName = name ?: creds.accountName, premium = premium)
    }

    /**
     * Fetches a direct authenticated audio stream via Innertube `player`.
     * Returns `null` if no direct playable URL is returned (caller falls back to NewPipe).
     */
    fun fetchStream(
        videoId: String,
        creds: YouTubeCredentials,
        preferM4a: Boolean = false,
    ): StreamUrl? {
        // Try ANDROID_MUSIC first (returns direct URLs including itag 141 for Premium),
        // then IOS as a secondary authenticated client.
        val clients = listOf(
            ClientSpec("ANDROID_MUSIC", "7.29.52", "com.google.android.apps.youtube.music/7.29.52 (Linux; U; Android 14) gzip", "21"),
            ClientSpec("IOS_MUSIC", "7.29", "com.google.ios.youtubemusic/7.29 (iPhone16,2; U; CPU iOS 18_1 like Mac OS X)", "26"),
        )
        for (c in clients) {
            val stream = runCatching { fetchWithClient(videoId, creds, c, preferM4a) }
                .onFailure { Log.d(TAG, "innertube ${c.name} failed for $videoId: ${it.message}") }
                .getOrNull()
            if (stream != null) return stream
        }
        return null
    }

    private data class ClientSpec(val name: String, val version: String, val ua: String, val clientId: String)

    private fun fetchWithClient(
        videoId: String,
        creds: YouTubeCredentials,
        c: ClientSpec,
        preferM4a: Boolean,
    ): StreamUrl? {
        val visitor = creds.visitorData?.let { ""","visitorData":"${escapeJson(it)}"""" } ?: ""
        val body = """
            {
              "videoId": "${escapeJson(videoId)}",
              "contentCheckOk": true,
              "racyCheckOk": true,
              "context": {
                "client": {
                  "clientName": "${c.name}",
                  "clientVersion": "${c.version}",
                  "hl": "en",
                  "gl": "US"$visitor
                }
              }
            }
        """.trimIndent()
        val resp = postInnertube(
            url = "${YouTubeAuth.MUSIC_ORIGIN}/youtubei/v1/player?prettyPrint=false",
            body = body,
            creds = creds,
            origin = YouTubeAuth.MUSIC_ORIGIN,
            userAgent = c.ua,
            clientNameHeader = c.clientId,
            clientVersionHeader = c.version,
        ) ?: return null

        val root = json.parseToJsonElement(resp).jsonObject
        val status = root["playabilityStatus"]?.jsonObject?.get("status")?.jsonPrimitive?.contentOrNull
        if (status != "OK") return null
        val durationMs = root["videoDetails"]?.jsonObject
            ?.get("lengthSeconds")?.jsonPrimitive?.longOrNull
            ?.takeIf { it > 0 }?.times(1000L)
        val formats = root["streamingData"]?.jsonObject?.get("adaptiveFormats")?.jsonArray
            ?: return null
        return YouTubeAuth.pickAdaptiveAudio(formats, durationMs, preferM4a = preferM4a)
    }

    private fun postInnertube(
        url: String,
        body: String,
        creds: YouTubeCredentials,
        origin: String,
        userAgent: String,
        clientNameHeader: String? = null,
        clientVersionHeader: String? = null,
    ): String? {
        val rb = Request.Builder()
            .url(url)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("User-Agent", userAgent)
            .header("Cookie", creds.cookie)
            .header("Authorization", YouTubeAuth.sapisidHash(creds.sapisid, origin))
            .header("Origin", origin)
            .header("X-Origin", origin)
            .header("Referer", "$origin/")
            .header("X-Goog-AuthUser", "0")
        creds.visitorData?.let { rb.header("X-Goog-Visitor-Id", it) }
        clientNameHeader?.let { rb.header("X-YouTube-Client-Name", it) }
        clientVersionHeader?.let { rb.header("X-YouTube-Client-Version", it) }

        http.newCall(rb.build()).execute().use { resp ->
            if (!resp.isSuccessful) return null
            return resp.body?.string()
        }
    }

    private fun findAccountName(el: kotlinx.serialization.json.JsonElement): String? = when (el) {
        is JsonObject -> {
            el["accountName"]?.let { acc ->
                val runs = (acc as? JsonObject)?.get("runs") as? JsonArray
                val text = (runs?.firstOrNull() as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull
                    ?: (acc as? JsonObject)?.get("simpleText")?.jsonPrimitive?.contentOrNull
                if (!text.isNullOrBlank()) return text
            }
            el.values.firstNotNullOfOrNull { findAccountName(it) }
        }
        is JsonArray -> el.firstNotNullOfOrNull { findAccountName(it) }
        is JsonPrimitive -> null
    }

    private fun escapeJson(s: String): String = buildString {
        for (ch in s) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                else -> append(ch)
            }
        }
    }

    companion object {
        private const val TAG = "SyncTubeAuth"
        private const val PROBE_VIDEO_ID = "dQw4w9WgXcQ"
    }
}
