@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package com.c715.player

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.media3.common.*
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.PlayerView

class MainActivity : Activity() {
    private lateinit var player: ExoPlayer
    private lateinit var selector: DefaultTrackSelector
    private lateinit var view: PlayerView
    private var tunneling = true
    private var forceDts = true
    private var menu: AlertDialog? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        createPlayer()

        if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), 1)
        else open(intent)
    }

    private val names = mapOf("DD" to C.ENCODING_AC3, "DD+" to C.ENCODING_E_AC3,
        "DTS" to C.ENCODING_DTS, "DTS-HD" to C.ENCODING_DTS_HD, "TrueHD" to C.ENCODING_DOLBY_TRUEHD)

    private fun createPlayer() {
        selector = DefaultTrackSelector(this)
        applyTunneling()
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                if (!forceDts) return DefaultAudioSink.Builder(context).build()
                val detected = AudioCapabilities.getCapabilities(context)
                val encodings = (names.values.filter { detected.supportsEncoding(it) } +
                    C.ENCODING_PCM_16BIT + C.ENCODING_DTS).distinct().toIntArray()
                // No context here, so Media3 uses this list instead of re-detecting
                @Suppress("DEPRECATION")
                return DefaultAudioSink.Builder()
                    .setAudioCapabilities(AudioCapabilities(encodings, maxOf(8, detected.maxChannelCount)))
                    .build()
            }
        }.setEnableDecoderFallback(true)
        player = ExoPlayer.Builder(this, renderers)
            .setTrackSelector(selector).build()
        player.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
        view = PlayerView(this)   // SurfaceView: required for tunneling and HDR
        view.player = player
        view.setShowSubtitleButton(true)
        setContentView(view)

        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                toast("Error: ${error.errorCodeName}")
                if (tunneling) {          // retry once without tunneling
                    tunneling = false; applyTunneling(); player.prepare()
                }
            }
            override fun onTracksChanged(tracks: Tracks) {
                if (tracks.containsType(C.TRACK_TYPE_AUDIO) && !tracks.isTypeSupported(C.TRACK_TYPE_AUDIO))
                    toast("This audio format can't be played or passed through")
            }
        })
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioTrackInitialized(
                eventTime: AnalyticsListener.EventTime, config: AudioSink.AudioTrackConfig
            ) {
                val out = names.entries.firstOrNull { it.value == config.encoding }
                    ?.let { "${it.key} passthrough" } ?: "PCM"
                toast("Audio: $out | Tunneled: ${if (config.tunneling) "yes" else "no"}")
            }
        })
    }

    private fun applyTunneling() {
        selector.parameters = selector.buildUponParameters().setTunnelingEnabled(tunneling).build()
    }

    private fun open(i: Intent?) {
        val uri = i?.data
        if (uri != null) play(uri) else showMenu()
    }

    private fun play(uri: Uri) {
        player.setMediaItem(MediaItem.fromUri(uri))
        player.prepare()
        player.play()
    }

    private fun showMenu() {
        player.pause()
        val videos = mutableListOf<Pair<String, Uri>>()
        val base = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val volumes = if (android.os.Build.VERSION.SDK_INT >= 29)
            MediaStore.getExternalVolumeNames(this).map { MediaStore.Video.Media.getContentUri(it) }
        else listOf(base)
        for (v in volumes) contentResolver.query(v, arrayOf("_id", "_display_name"), null, null, "_display_name")?.use {
            while (it.moveToNext()) videos += (it.getString(1) ?: "Video") to ContentUris.withAppendedId(v, it.getLong(0))
        }
        val caps = AudioCapabilities.getCapabilities(this)
        val report = names.entries.joinToString("  ") { "${it.key}:${if (caps.supportsEncoding(it.value)) "yes" else "no"}" }
        val items = listOf("Tunneling: ${if (tunneling) "ON" else "OFF"}") .plus("Force DTS: ${if (forceDts) "ON" else "OFF"}") + videos.map { it.first }
        menu?.dismiss()
        menu = AlertDialog.Builder(this).setTitle("Passthrough  $report")
            .setItems(items.toTypedArray()) { _, n ->
                if (n == 0) { tunneling = !tunneling; applyTunneling(); showMenu() }
                else if (n == 1) { forceDts = !forceDts; player.release(); createPlayer(); showMenu() }
                else play(videos[n - 2].second)
            }.show()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) = open(intent)

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); intent = i; menu?.dismiss(); open(i) }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean =
        if (e.keyCode != KeyEvent.KEYCODE_BACK && view.dispatchKeyEvent(e)) true else super.dispatchKeyEvent(e)

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (player.playbackState != Player.STATE_IDLE && player.isPlaying) showMenu() else super.onBackPressed()
    }

    override fun onStop() { super.onStop(); player.pause() }
    override fun onDestroy() { menu?.dismiss(); player.release(); super.onDestroy() }
}
