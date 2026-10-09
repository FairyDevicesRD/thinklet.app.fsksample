package ai.fd.droid.app.fsksample.fsk

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * codeをFSK変調した音声として再生するプレイヤー。
 *
 * 解放は不要で、生成後いつでも [play] を呼べる。同じインスタンスで同時に再生できるのは
 * 1つだけで、再生中の呼び出しは拒否される。
 *
 * [boostVolume] が true の場合、再生のたびに STREAM_MUSIC の音量を最大に設定する。
 * 再生後に元の音量へは戻さない。
 *
 * [config] で信号のパラメータを指定する。
 */
class FskPlayer(
    private val audioManager: AudioManager,
    private val boostVolume: Boolean = true,
    private val config: FskConfig = FskConfig(),
) {
    private val playLock = Mutex()
    private val generator = FskSignalGenerator(config)

    /**
     * [code]をFSK変調して再生し、再生が終わるまで中断する。
     *
     * [code]は0〜255で、範囲外の場合は [IllegalArgumentException] を投げる。
     *
     * この関数はキャンセル可能で、キャンセルされると送信は途中で停止する。
     */
    suspend fun play(code: Int): FskPlayResult {
        require(code in 0..255) { "code must be 0..255 (was $code)" }
        if (!playLock.tryLock()) {
            return FskPlayResult.Busy
        }
        try {
            return withContext(Dispatchers.IO) { playInternal(code) }
        } finally {
            playLock.unlock()
        }
    }

    private suspend fun playInternal(code: Int): FskPlayResult {
        val soundData = generator.generate(code)
        if (boostVolume) {
            val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val targetVolume = (maxVolume * VOLUME_RATIO).roundToInt().coerceIn(0, maxVolume)
            try {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVolume, 0)
            } catch (e: SecurityException) {
                return FskPlayResult.Failed(e)
            }
        }
        val track =
            try {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_UNKNOWN)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(config.sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(soundData.size)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .build()
            } catch (e: UnsupportedOperationException) {
                return FskPlayResult.Failed(e)
            }
        try {
            val written = track.write(soundData, 0, soundData.size)
            if (written != soundData.size) {
                return FskPlayResult.Failed(
                    IllegalStateException("AudioTrack.write() returned $written for ${soundData.size} bytes")
                )
            }
            try {
                track.play()
            } catch (e: IllegalStateException) {
                return FskPlayResult.Failed(e)
            }
            // 再生完了まで待つ。durationMsは推定値でしかなくオーディオHAL側の出力開始遅延を
            // 考慮していないため、安全マージンを載せて確実に再生完了してから次のplay()を
            // 受け付けるようにする。
            val durationMs = soundData.size / 2L * 1000L / config.sampleRate
            delay(durationMs + PLAYBACK_MARGIN_MS)
            return FskPlayResult.Played
        } finally {
            track.release()
        }
    }

    private companion object {
        // 再生完了の推定に対する安全マージン。オーディオHAL側の出力開始遅延を吸収する。
        const val PLAYBACK_MARGIN_MS = 150L

        // 最大音量の何倍で送信するか。
        const val VOLUME_RATIO = 1.0
    }
}
