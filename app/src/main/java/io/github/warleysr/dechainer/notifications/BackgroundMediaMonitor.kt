package io.github.warleysr.dechainer.notifications

import android.content.Context
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import timber.log.Timber

/**
 * Observes active Android [MediaController] sessions via [MediaSessionManager] and reports
 * the deduplicated set of packages currently playing local media ([PlaybackState.STATE_PLAYING]
 * with local playback type, excluding remote Cast sessions).
 *
 * All callbacks are dispatched on [handler].
 */
class BackgroundMediaMonitor(
    private val context: Context,
    private val handler: Handler,
    private val onPlayingPackagesChanged: (Set<String>) -> Unit
) {
    private val mediaSessionManager: MediaSessionManager? =
        context.getSystemService(MediaSessionManager::class.java)
    private val componentName = MediaSessionMonitorService.componentName(context)

    private var started = false
    private val trackedControllers = mutableMapOf<MediaController, MediaController.Callback>()
    private var lastReportedPlaying: Set<String> = emptySet()

    private val sessionsChangedListener =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            updateControllers(controllers.orEmpty())
        }

    fun start(): Boolean {
        if (started) return true
        val manager = mediaSessionManager ?: return false
        if (!MediaSessionMonitorService.isEnabled(context)) return false
        return try {
            manager.addOnActiveSessionsChangedListener(sessionsChangedListener, componentName, handler)
            started = true
            updateControllers(manager.getActiveSessions(componentName))
            true
        } catch (e: SecurityException) {
            Timber.w(e, "Notification access not granted; cannot monitor background media")
            started = false
            false
        } catch (e: Exception) {
            Timber.w(e, "Failed to start BackgroundMediaMonitor")
            started = false
            false
        }
    }

    fun stop() {
        if (started) {
            runCatching { mediaSessionManager?.removeOnActiveSessionsChangedListener(sessionsChangedListener) }
            started = false
        }
        clearControllers()
        if (lastReportedPlaying.isNotEmpty()) {
            lastReportedPlaying = emptySet()
            onPlayingPackagesChanged(emptySet())
        }
    }

    fun isStarted(): Boolean = started

    /**
     * Best-effort media pause/stop via [MediaController.TransportControls] for [packageName].
     */
    fun stopPlayback(packageName: String) {
        trackedControllers.keys
            .filter { it.packageName == packageName }
            .forEach { controller ->
                runCatching { controller.transportControls.pause() }
                runCatching { controller.transportControls.stop() }
            }
    }

    private fun updateControllers(controllers: List<MediaController>) {
        clearControllers()
        val ownPkg = context.packageName
        controllers.forEach { controller ->
            if (controller.packageName == ownPkg) return@forEach
            val callback = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    recomputePlayingPackages()
                }

                override fun onAudioInfoChanged(info: MediaController.PlaybackInfo) {
                    recomputePlayingPackages()
                }

                override fun onSessionDestroyed() {
                    trackedControllers.remove(controller)
                    recomputePlayingPackages()
                }
            }
            runCatching {
                controller.registerCallback(callback, handler)
                trackedControllers[controller] = callback
            }
        }
        recomputePlayingPackages()
    }

    private fun clearControllers() {
        trackedControllers.forEach { (controller, callback) ->
            runCatching { controller.unregisterCallback(callback) }
        }
        trackedControllers.clear()
    }

    private fun recomputePlayingPackages() {
        val playing = trackedControllers.keys
            .asSequence()
            .filter { isLocallyPlaying(it.playbackState?.state, it.playbackInfo.playbackType) }
            .mapNotNull { it.packageName }
            .toSet()

        if (playing != lastReportedPlaying) {
            Timber.d("BackgroundMediaMonitor: playing packages changed $lastReportedPlaying -> $playing")
            lastReportedPlaying = playing
            onPlayingPackagesChanged(playing)
        }
    }

    companion object {
        internal fun isLocallyPlaying(playbackState: Int?, playbackType: Int?): Boolean {
            if (playbackState != PlaybackState.STATE_PLAYING) return false
            if (playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE) return false
            return true
        }
    }
}
