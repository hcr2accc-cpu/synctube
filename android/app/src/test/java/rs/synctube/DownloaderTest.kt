package rs.synctube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DownloaderTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun sanitizesFilenamesAndPreservesSerbian() {
        assertEquals(
            "Đorđe Balašević — Priča o Vasi Ladačkom (Official)",
            AudioDownloader.sanitizeFileName("Đorđe Balašević — Priča o Vasi Ladačkom (Official)"),
        )
        assertEquals(
            "Artist Song Remix Live 2026",
            AudioDownloader.sanitizeFileName("Artist: Song / Remix? *Live* <2026>"),
        )
        assertEquals("pesma", AudioDownloader.sanitizeFileName("...   ..."))
        assertEquals(120, AudioDownloader.sanitizeFileName("a".repeat(200)).length)
    }

    @Test fun formatsSingleAndPlaylistFilenames() {
        assertEquals("Pesma 1.m4a", AudioDownloader.trackFileName(null, "Pesma: 1", "m4a"))
        assertEquals("01 - Prva pesma.m4a", AudioDownloader.trackFileName(0 to 12, "Prva pesma", "m4a"))
        assertEquals("010 - Deseta.m4a", AudioDownloader.trackFileName(9 to 120, "Deseta", "m4a"))
    }

    @Test fun parsesContentRangeTotal() {
        assertEquals(3_456_789L, AudioDownloader.parseContentRangeTotal("bytes 0-1048575/3456789"))
        assertNull(AudioDownloader.parseContentRangeTotal("bytes */*"))
        assertNull(AudioDownloader.parseContentRangeTotal(null))
    }

    @Test fun prefersM4aForOfflineDownloads() {
        val formats = Json.parseToJsonElement(
            """
            [
              {"itag": 251, "url": "https://cdn/opus", "averageBitrate": 160000, "mimeType": "audio/webm; codecs=\"opus\""},
              {"itag": 140, "url": "https://cdn/m4a", "averageBitrate": 128000, "mimeType": "audio/mp4; codecs=\"mp4a.40.2\""}
            ]
            """.trimIndent(),
        ).jsonArray

        val playback = YouTubeAuth.pickAdaptiveAudio(formats, 180_000L, preferM4a = false)
        assertNotNull(playback)
        assertEquals("https://cdn/opus", playback!!.url)

        val offline = YouTubeAuth.pickAdaptiveAudio(formats, 180_000L, preferM4a = true)
        assertNotNull(offline)
        assertEquals("https://cdn/m4a", offline!!.url)
    }

    @Test fun existingPlaylistsJsonLoadsUnchanged() {
        val dir = tmp.newFolder("lib")
        File(dir, "playlists.json").writeText(
            """
            [
              {
                "id": "11111111-2222-3333-4444-555555555555",
                "name": "Moja lista",
                "tracks": [
                  {"youtube_id": "dQw4w9WgXcQ", "title": "Pesma 1", "duration_ms": 212000}
                ]
              }
            ]
            """.trimIndent(),
        )
        val loaded = Library.load(dir)
        assertEquals(1, loaded.playlists.size)
        assertEquals("Moja lista", loaded.playlists[0].name)
        assertEquals("dQw4w9WgXcQ", loaded.playlists[0].tracks[0].youtubeId)
    }
}
