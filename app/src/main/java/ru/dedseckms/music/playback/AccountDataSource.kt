@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package ru.dedseckms.music.playback

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import java.io.IOException
import ru.dedseckms.music.MusicApp
import ru.dedseckms.music.data.LocalStore
import ru.dedseckms.music.data.NavApi

/** Media sessions expose only opaque song IDs. Authentication stays inside the data source. */
class AccountDataSource(private val app: MusicApp, private val preload: Boolean = false) : DataSource {
    private val network = AccountNetworkDataSource(app)
    private var delegate: DataSource? = null
    private var publicUri: Uri? = null
    private var accountId: String? = null
    private var sourceStore: LocalStore? = null
    private var sourceSong: ru.dedseckms.music.data.Song? = null
    private val listeners = mutableListOf<TransferListener>()
    override fun addTransferListener(transferListener: TransferListener) { listeners += transferListener }
    override fun open(dataSpec: DataSpec): Long {
        val credentials = app.credentials.active() ?: throw IOException("Войди в аккаунт")
        if (dataSpec.uri.scheme != "dedsec" || dataSpec.uri.host != credentials.accountId) throw IOException("Аккаунт воспроизведения изменился")
        val id = dataSpec.uri.lastPathSegment ?: throw IOException("Нет идентификатора трека")
        val store = LocalStore(app, credentials.accountId)
        val song = (app.playbackSongs["${credentials.accountId}:$id"] ?: store.offlineSong(id))?.let(store::contentRatedSong)
        if (store.childMode() && song?.let { !ru.dedseckms.music.data.ContentPolicy.allowed(it, true) } == true) {
            throw IOException(ru.dedseckms.music.data.ContentPolicy.BLOCKED_MESSAGE)
        }
        accountId = credentials.accountId; sourceSong = song; sourceStore = store
        // Published audio files are atomically renamed only after validation. No full-library scan here.
        val localAudio = store.audioFile(id)
        val offline = localAudio.isFile && localAudio.length() > 0
        val target: Uri
        val source: DataSource
        if (offline) {
            target = Uri.fromFile(store.audioFile(id)); source = FileDataSource()
        } else {
            target = dataSpec.uri
            source = if (song != null) runCatching { app.audioPreloadCache.source(DataSource.Factory { network }, audioCacheKey(credentials.accountId, song), preload) }.getOrElse { network }
                else network
        }
        publicUri = dataSpec.uri
        listeners.forEach(source::addTransferListener)
        delegate = source
        try { return source.open(dataSpec.withUri(target)) }
        catch (_: IOException) { runCatching { source.close() }; throw IOException("Трек недоступен. Проверь подключение или офлайн-копию") }
    }
    /** Cancellation belongs only to this source, never another player/preload request. */
    fun cancel() { network.cancel() }
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = try {
        val account = accountId ?: throw IOException("Источник закрыт")
        if (app.credentials.activeId() != account) throw IOException("Аккаунт изменился")
        if (sourceStore?.childMode() == true && sourceSong?.let { ru.dedseckms.music.data.ContentPolicy.allowed(sourceStore?.contentRatedSong(it) ?: it, true) } == false) {
            throw IOException(ru.dedseckms.music.data.ContentPolicy.BLOCKED_MESSAGE)
        }
        delegate?.read(buffer, offset, length) ?: throw IOException("Источник закрыт")
    } catch (_: IOException) { throw IOException("Передача аудио прервана") }
    override fun getUri(): Uri? = publicUri
    override fun getResponseHeaders(): Map<String, List<String>> = delegate?.responseHeaders.orEmpty()
    override fun close() { try { delegate?.close() } finally { delegate = null; publicUri = null; accountId = null; sourceSong = null; sourceStore = null } }
}

/** Only this upstream resolves authentication; cache metadata and session URIs remain opaque. */
private class AccountNetworkDataSource(private val app: MusicApp) : DataSource {
    private val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var call: okhttp3.Call? = null
    private val source = OkHttpDataSource.Factory(okhttp3.Call.Factory { request ->
        NavApi.httpClient().newCall(request).also { next -> call = next; if (cancelled.get()) next.cancel() }
    }).createDataSource()
    private var publicUri: Uri? = null
    override fun addTransferListener(listener: TransferListener) = source.addTransferListener(listener)
    override fun open(dataSpec: DataSpec): Long {
        if (cancelled.get()) throw IOException("Предзагрузка отменена")
        val credentials = app.credentials.active() ?: throw IOException("Войди в аккаунт")
        if (dataSpec.uri.scheme != "dedsec" || dataSpec.uri.host != credentials.accountId) throw IOException("Аккаунт изменился")
        val id = dataSpec.uri.lastPathSegment ?: throw IOException("Нет идентификатора трека")
        publicUri = dataSpec.uri
        val target = Uri.parse(NavApi(credentials).url("stream", listOf("id" to id, "format" to "raw")).toString())
        return source.open(dataSpec.withUri(target))
    }
    fun cancel() { cancelled.set(true); call?.cancel() }
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = source.read(buffer, offset, length)
    override fun getUri(): Uri? = publicUri
    override fun getResponseHeaders(): Map<String, List<String>> = source.responseHeaders
    override fun close() { try { source.close() } finally { call = null; publicUri = null } }
}
