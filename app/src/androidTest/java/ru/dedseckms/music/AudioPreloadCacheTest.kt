@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package ru.dedseckms.music

import android.net.Uri
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import ru.dedseckms.music.data.*
import ru.dedseckms.music.playback.AccountDataSource
import ru.dedseckms.music.playback.audioCacheKey
import ru.dedseckms.music.playback.audioPreloadBytes

class AudioPreloadCacheTest {
    @Test fun cachedPrefixIsReusedButCannotBypassRatingOrAccountChecks() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MusicApp
        val previous = app.credentials.active()
        val credentials = Credentials("https://cache-test.example.test", "cache-${UUID.randomUUID()}", "unused-secret")
        val store = LocalStore(app, credentials.accountId)
        val song = Song("cached-${UUID.randomUUID()}", "Cached", "Test", contentRating = ContentRating.CLEAN)
        val uri = Uri.Builder().scheme("dedsec").authority(credentials.accountId).appendPath(song.id).build()
        val payload = ByteArray(4096) { (it % 127).toByte() }
        val spec = DataSpec.Builder().setUri(uri).setLength(payload.size.toLong()).build()
        try {
            app.credentials.save(credentials)
            app.playbackSongs["${credentials.accountId}:${song.id}"] = song
            val writer = app.audioPreloadCache.source(DataSource.Factory { ByteArrayDataSource(payload) }, audioCacheKey(credentials.accountId, song), true)
            try {
                writer.open(spec)
                val buffer = ByteArray(payload.size)
                var total = 0
                while (total < buffer.size) { val count = writer.read(buffer, total, buffer.size - total); if (count < 0) break; total += count }
                assertArrayEquals(payload, buffer)
            } finally { writer.close() }
            // The real player source has no usable HTTP origin here: these bytes must come from shared cache.
            val playerSource = AccountDataSource(app)
            try {
                playerSource.open(spec)
                val buffer = ByteArray(payload.size / 2)
                var total = 0
                while (total < buffer.size) { val count = playerSource.read(buffer, total, buffer.size - total); if (count < 0) break; total += count }
                assertArrayEquals(payload.copyOfRange(0, buffer.size), buffer)
                store.childMode(true)
                store.updateContentRating(song, ContentRating.EXPLICIT, true)
                assertThrows(IOException::class.java) { playerSource.read(ByteArray(1), 0, 1) }
            } finally { playerSource.close() }
            val blocked = AccountDataSource(app)
            try { assertThrows(IOException::class.java) { blocked.open(spec) } } finally { blocked.close() }
            app.credentials.logout()
            val switched = AccountDataSource(app)
            try { assertThrows(IOException::class.java) { switched.open(spec) } } finally { switched.close() }
        } finally {
            app.playbackSongs.remove("${credentials.accountId}:${song.id}")
            if (app.credentials.activeId() == credentials.accountId) app.credentials.logout()
            if (previous != null) app.credentials.save(previous)
            java.io.File(app.filesDir, "accounts/${credentials.accountId}").deleteRecursively()
            app.getSharedPreferences("account_${credentials.accountId}", 0).edit().clear().commit()
        }
    }

    @Test fun prefixCachingStopsAtShortFileEofAndReadsItWithoutAnotherUpstream() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MusicApp
        val song = Song("short-${UUID.randomUUID()}", "Short", "Test")
        val uri = Uri.parse("dedsec://test/${song.id}")
        val key = audioCacheKey("short-account", song)
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val factory = DataSource.Factory { calls.incrementAndGet(); ByteArrayDataSource(ByteArray(100) { 7 }) }
        val writer = app.audioPreloadCache.source(factory, key, true)
        try {
            writer.open(DataSpec.Builder().setUri(uri).setLength(audioPreloadBytes(song)).build())
            val bytes = ByteArray(1024)
            var total = 0
            while (true) { val count = writer.read(bytes, 0, bytes.size); if (count < 0) break; total += count }
            assertEquals(100, total)
        } finally { writer.close() }
        val before = calls.get()
        val reader = app.audioPreloadCache.source(factory, key, false)
        try {
            reader.open(DataSpec.Builder().setUri(uri).build())
            val bytes = ByteArray(1024)
            assertEquals(100, reader.read(bytes, 0, bytes.size))
            assertEquals(-1, reader.read(bytes, 0, bytes.size))
            assertEquals(before, calls.get())
        } finally { reader.close() }
    }
}
