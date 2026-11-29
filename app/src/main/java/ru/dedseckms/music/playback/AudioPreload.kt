@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package ru.dedseckms.music.playback

import android.content.Context
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File
import ru.dedseckms.music.data.Song
import ru.dedseckms.music.data.sha256

/** One bounded prefix per successor; compressed/lossless and unknown sizes share a hard byte ceiling. */
internal fun audioPreloadBytes(song: Song): Long = if (song.size > 0 && song.duration > 0) {
    (song.size.toDouble() / song.duration * 6).coerceIn(64 * 1024.0, 512 * 1024.0).toLong()
} else 512 * 1024L

/** The key contains no signed URL and separates accounts, formats, and replaced recordings. */
internal fun audioCacheKey(account: String, song: Song): String = sha256(listOf(account, song.id, "raw",
    song.size.toString(), song.duration.toString(), song.sourceFilename, song.contentType, song.suffix).joinToString("\u0000"))

/** Process lifetime ownership avoids releasing cache spans while a cancelled network read is unwinding. */
class AudioPreloadCache(context: Context) {
    private val cache by lazy {
        SimpleCache(File(context.cacheDir, "audio-preload-v1"), LeastRecentlyUsedCacheEvictor(16 * 1024 * 1024L),
            StandaloneDatabaseProvider(context.applicationContext))
    }

    internal fun source(upstream: DataSource.Factory, key: String, write: Boolean): DataSource = CacheDataSource.Factory()
        .setCache(cache).setCacheKeyFactory { key }.setUpstreamDataSourceFactory(upstream)
        .setCacheWriteDataSinkFactory(if (write) CacheDataSink.Factory().setCache(cache) else null)
        // Playback never waits for a preload writer's cache hole. A cache failure falls back to streaming.
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR).createDataSource()
}
