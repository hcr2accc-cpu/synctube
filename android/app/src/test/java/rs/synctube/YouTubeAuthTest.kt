package rs.synctube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeAuthTest {
    @Test
    fun extractsValidSignedInCredentials() {
        val raw = "PREF=f6=40000000; SAPISID=abc123/xyz; LOGIN_INFO=AFmmF2sw; VISITOR_INFO1_LIVE=v1"
        val creds = YouTubeAuth.extractCredentials(raw, "Cgtest")
        assertNotNull(creds)
        assertEquals("abc123/xyz", creds!!.sapisid)
        assertEquals("Cgtest", creds.visitorData)
        assertTrue(creds.cookie.contains("SAPISID=abc123/xyz"))
    }

    @Test
    fun rejectsSignedOutCookies() {
        assertNull(YouTubeAuth.extractCredentials("PREF=f6=40000000; YSC=123"))
        assertNull(YouTubeAuth.extractCredentials("SAPISID=abc; PREF=1")) // no LOGIN_INFO/SID
        assertNull(YouTubeAuth.extractCredentials("LOGIN_INFO=abc; PREF=1")) // no SAPISID
    }

    @Test
    fun computesSapisidHash() {
        // Known deterministic vector: sha1("1700000000 test_sapisid https://music.youtube.com")
        val h = YouTubeAuth.sapisidHash("test_sapisid", "https://music.youtube.com", 1700000000L)
        assertTrue(h.startsWith("SAPISIDHASH 1700000000_"))
        assertEquals("SAPISIDHASH 1700000000_".length + 40, h.length)
    }

    @Test
    fun picksPremiumFormat141OverOpus() {
        val formats = Json.parseToJsonElement(
            """
            [
              {"itag": 251, "url": "https://rr1.googlevideo.com/opus", "mimeType": "audio/webm; codecs=\"opus\"", "averageBitrate": 132000},
              {"itag": 141, "url": "https://rr1.googlevideo.com/prem", "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "averageBitrate": 256000},
              {"itag": 137, "url": "https://rr1.googlevideo.com/vid", "mimeType": "video/mp4"}
            ]
            """.trimIndent(),
        ).jsonArray
        val picked = YouTubeAuth.pickAdaptiveAudio(formats, 213_000L)
        assertNotNull(picked)
        assertEquals("https://rr1.googlevideo.com/prem", picked!!.url)
        assertEquals(213_000L, picked.durationMs)
        assertNotNull(picked.quality)
        assertTrue(picked.quality!!.premium)
        assertEquals("Premium · 256 kbps", picked.quality!!.label())
    }

    @Test
    fun fallsBackToOpusWithoutPremium() {
        val formats = Json.parseToJsonElement(
            """
            [
              {"itag": 140, "url": "https://rr1.googlevideo.com/aac", "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "averageBitrate": 128000},
              {"itag": 251, "url": "https://rr1.googlevideo.com/opus", "mimeType": "audio/webm; codecs=\"opus\"", "averageBitrate": 130000}
            ]
            """.trimIndent(),
        ).jsonArray
        val picked = YouTubeAuth.pickAdaptiveAudio(formats, 180_000L)
        assertNotNull(picked)
        assertEquals("https://rr1.googlevideo.com/opus", picked!!.url)
        assertFalse(picked.quality!!.premium)
        assertEquals("Opus · 130 kbps", picked.quality!!.label())
    }

    @Test
    fun uiStateSoloDetection() {
        assertTrue(UiState(solo = true, joined = true).isSolo)
        assertTrue(UiState(joined = true, members = listOf(Member("1", "Ana"))).isSolo)
        assertFalse(UiState(joined = true, members = listOf(Member("1", "Ana"), Member("2", "Bojan"))).isSolo)
        assertFalse(UiState(joined = false).isSolo)
    }
}
