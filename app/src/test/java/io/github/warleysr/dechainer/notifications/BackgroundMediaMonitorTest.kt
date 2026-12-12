package io.github.warleysr.dechainer.notifications

import android.media.session.MediaController
import android.media.session.PlaybackState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundMediaMonitorTest {

    @Test
    fun locallyPlayingIsTrueOnlyForLocalStatePlaying() {
        assertTrue(
            BackgroundMediaMonitor.isLocallyPlaying(
                playbackState = PlaybackState.STATE_PLAYING,
                playbackType = MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL
            )
        )
        assertTrue(
            BackgroundMediaMonitor.isLocallyPlaying(
                playbackState = PlaybackState.STATE_PLAYING,
                playbackType = null
            )
        )
    }

    @Test
    fun remoteCastPlaybackIsExcluded() {
        assertFalse(
            BackgroundMediaMonitor.isLocallyPlaying(
                playbackState = PlaybackState.STATE_PLAYING,
                playbackType = MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE
            )
        )
    }

    @Test
    fun nonPlayingStatesAreExcluded() {
        assertFalse(BackgroundMediaMonitor.isLocallyPlaying(PlaybackState.STATE_PAUSED, MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL))
        assertFalse(BackgroundMediaMonitor.isLocallyPlaying(PlaybackState.STATE_STOPPED, MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL))
        assertFalse(BackgroundMediaMonitor.isLocallyPlaying(PlaybackState.STATE_BUFFERING, MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL))
        assertFalse(BackgroundMediaMonitor.isLocallyPlaying(PlaybackState.STATE_NONE, MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL))
        assertFalse(BackgroundMediaMonitor.isLocallyPlaying(null, MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL))
    }
}
