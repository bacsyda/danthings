package com.dat.danthings

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper

/** Theo dõi mọi phiên phát nhạc đang hoạt động và báo phiên đang phát cho island. */
class MediaWatcher(private val ctx: Context, private val component: ComponentName) {

    private val msm = ctx.getSystemService(MediaSessionManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val controllers =
        LinkedHashMap<MediaSession.Token, Pair<MediaController, MediaController.Callback>>()
    private var lastPlaying: MediaSession.Token? = null

    private val sessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { update(it.orEmpty()) }

    fun start() {
        try {
            msm.addOnActiveSessionsChangedListener(sessionsListener, component, handler)
            update(msm.getActiveSessions(component))
        } catch (e: SecurityException) {
            // chưa bật Truy cập thông báo
        }
    }

    fun stop() {
        try { msm.removeOnActiveSessionsChangedListener(sessionsListener) } catch (e: Exception) {}
        controllers.values.forEach { (c, cb) -> try { c.unregisterCallback(cb) } catch (e: Exception) {} }
        controllers.clear()
        IslandHub.music(null)
    }

    private fun update(list: List<MediaController>) {
        val tokens = list.map { it.sessionToken }.toSet()
        controllers.keys.filter { it !in tokens }.forEach { t ->
            controllers.remove(t)?.let { (c, cb) -> try { c.unregisterCallback(cb) } catch (e: Exception) {} }
        }
        list.forEach { c ->
            if (!controllers.containsKey(c.sessionToken)) {
                val cb = object : MediaController.Callback() {
                    override fun onPlaybackStateChanged(state: PlaybackState?) { publish() }
                    override fun onMetadataChanged(metadata: MediaMetadata?) { publish() }
                    override fun onSessionDestroyed() {
                        handler.post {
                            controllers.remove(c.sessionToken)?.let { (cc, cbb) ->
                                try { cc.unregisterCallback(cbb) } catch (e: Exception) {}
                            }
                            publish()
                        }
                    }
                }
                c.registerCallback(cb, handler)
                controllers[c.sessionToken] = c to cb
            }
        }
        publish()
    }

    private fun publish() {
        val all = controllers.values.map { it.first }
        val playing = all.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
        if (playing != null) lastPlaying = playing.sessionToken
        val c = playing ?: all.firstOrNull { it.sessionToken == lastPlaying }
        val meta = c?.metadata
        if (c == null || meta == null) {
            IslandHub.music(null)
            return
        }
        val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        if (title.isNullOrBlank()) {
            IslandHub.music(null)
            return
        }
        val artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
            ?: ""
        val art = meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: meta.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        IslandHub.music(IslandMusic(c, title, artist, art, playing != null))
    }
}
