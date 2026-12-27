package com.jarvis.assistant.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer

/** The one saved song embedded in APK assets (assets/song.m4a).
 *  Plays fully offline; no network, no YouTube. */
object EmbeddedSongPlayer {
    @Volatile private var player: MediaPlayer? = null

    @Synchronized
    fun play(context: Context): Boolean {
        stopLocked()
        return runCatching {
            val afd = context.applicationContext.assets.openFd("song.m4a")
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            afd.close()
            mp.setOnCompletionListener { stop() }
            mp.prepare()
            mp.start()
            player = mp
            mp.isPlaying
        }.getOrDefault(false)
    }

    @Synchronized
    fun stop() = stopLocked()

    private fun stopLocked() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
    }

    fun isPlaying(): Boolean = runCatching { player?.isPlaying == true }.getOrDefault(false)
}
