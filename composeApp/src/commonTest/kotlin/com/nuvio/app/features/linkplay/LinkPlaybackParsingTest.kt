package com.nuvio.app.features.linkplay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinkPlaybackParsingTest {

    @Test
    fun `blank input is rejected`() {
        val result = assertIs<NormalizedLink.Invalid>(normalizeLinkInput("   \n "))
        assertEquals(LinkPlaybackFailureReason.EmptyLink, result.reason)
    }

    @Test
    fun `scheme is added when the pasted link has none`() {
        val result = assertIs<NormalizedLink.Valid>(normalizeLinkInput(" example.com/movies/test.mp4 "))
        assertEquals("https://example.com/movies/test.mp4", result.url)
    }

    @Test
    fun `non http schemes are rejected`() {
        assertEquals(
            LinkPlaybackFailureReason.UnsupportedScheme,
            assertIs<NormalizedLink.Invalid>(normalizeLinkInput("ftp://example.com/a.mp4")).reason,
        )
        assertEquals(
            LinkPlaybackFailureReason.UnsupportedScheme,
            assertIs<NormalizedLink.Invalid>(normalizeLinkInput("magnet:?xt=urn:btih:abc")).reason,
        )
        assertEquals(
            LinkPlaybackFailureReason.UnsupportedScheme,
            assertIs<NormalizedLink.Invalid>(normalizeLinkInput("intent://example.com/a.mp4")).reason,
        )
    }

    @Test
    fun `host without a dot is rejected`() {
        val result = assertIs<NormalizedLink.Invalid>(normalizeLinkInput("notalink"))
        assertEquals(LinkPlaybackFailureReason.InvalidLink, result.reason)
    }

    @Test
    fun `hls and dash links get a stream type`() {
        assertEquals("hls", streamTypeForLink("application/vnd.apple.mpegurl", "https://cdn.example.com/master"))
        assertEquals("hls", streamTypeForLink(null, "https://cdn.example.com/master.m3u8?token=abc"))
        assertEquals("dash", streamTypeForLink("application/dash+xml", "https://cdn.example.com/manifest.mpd"))
        assertNull(streamTypeForLink("video/mp4", "https://cdn.example.com/movie.mp4"))
    }

    @Test
    fun `web pages are not treated as video`() {
        assertFalse(isPlayableLinkContentType("text/html; charset=utf-8", "https://example.com/watch/123"))
        assertFalse(isPlayableLinkContentType("application/json", "https://api.example.com/file/123"))
        assertTrue(isPlayableLinkContentType("video/mp4", "https://example.com/movie.mp4"))
        assertTrue(isPlayableLinkContentType("video/x-matroska", "https://example.com/movie.mkv"))
        assertTrue(isPlayableLinkContentType("application/octet-stream", "https://example.com/download/42"))
        assertTrue(isPlayableLinkContentType(null, "https://example.com/download/42"))
    }

    @Test
    fun `playlist served as plain text is still accepted`() {
        assertTrue(isPlayableLinkContentType("text/plain", "https://example.com/playlist.m3u8"))
        assertFalse(isPlayableLinkContentType("text/plain", "https://example.com/movie.mp4"))
    }

    @Test
    fun `title comes from the file name and drops the extension`() {
        assertEquals(
            "Movie Name 2024",
            titleFromLink("https://example.com/files/Movie%20Name%202024.mkv?token=1"),
        )
        assertEquals(
            "My Film",
            titleFromLink(
                url = "https://example.com/download/42",
                contentDisposition = "attachment; filename*=UTF-8''My%20Film.mp4",
            ),
        )
        assertEquals(
            "Holiday Clip",
            titleFromLink(
                url = "https://example.com/download/42",
                contentDisposition = "attachment; filename=\"Holiday Clip.mp4\"",
            ),
        )
        assertEquals(DefaultLinkPlaybackTitle, titleFromLink("https://example.com/"))
    }

    @Test
    fun `extension parsing ignores query and fragment`() {
        assertEquals("mkv", linkMediaExtension("https://example.com/a/b.mkv?x=1#t=10"))
        assertEquals("m3u8", linkMediaExtension("https://example.com/live/index.m3u8"))
        assertNull(linkMediaExtension("https://example.com/download/42"))
    }
}
