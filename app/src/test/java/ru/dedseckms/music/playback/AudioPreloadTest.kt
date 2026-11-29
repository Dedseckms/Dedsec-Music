package ru.dedseckms.music.playback

import org.junit.Assert.*
import org.junit.Test
import ru.dedseckms.music.data.Song

class AudioPreloadTest {
    @Test fun prefixesAreBoundedEvenForLosslessAndUnknownMetadata() {
        val song = Song("next", "Next", "Artist")
        assertEquals(512 * 1024L, audioPreloadBytes(song))
        assertEquals(64 * 1024L, audioPreloadBytes(song.copy(size = 100, duration = 100)))
        assertEquals(240_000L, audioPreloadBytes(song.copy(size = 12_000_000, duration = 300)))
        assertEquals(512 * 1024L, audioPreloadBytes(song.copy(size = Long.MAX_VALUE, duration = 1)))
    }
    @Test fun cacheKeysIsolateAccountsAndReplacementRecordingsWithoutExposingNames() {
        val song = Song("song-id", "Title", "Artist", size = 123, duration = 30)
        val key = audioCacheKey("account-a", song)
        assertEquals(64, key.length)
        assertNotEquals(key, audioCacheKey("account-b", song))
        assertNotEquals(key, audioCacheKey("account-a", song.copy(size = 124)))
        assertNotEquals(key, audioCacheKey("account-a", song.copy(contentType = "audio/flac", suffix = "flac")))
        assertFalse(key.contains(song.id))
    }
}
