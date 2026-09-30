package ai.fd.droid.app.fsksample

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * codeをFSK変調した音声として再生するプレイヤー。
 *
 * 再生中に新しい呼び出しがあった場合は拒否する(排他制御)。
 *
 * boostVolume が true の場合、STREAM_MUSIC の音量を最大に設定したまま
 * 維持し、再生ごとに元の音量へ戻すことはしない。
 */
class FskPlayer(
    private val audioManager: AudioManager,
    private val boostVolume: Boolean = true,
) {
    private val isPlaying = AtomicBoolean(false)
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    /** @return 再生を受け付けたら true、既に再生中で拒否した場合は false */
    fun play(code: Int): Boolean {
        if (!isPlaying.compareAndSet(false, true)) {
            Log.d(TAG, "Ignored play(code=$code): another playback is in progress")
            return false
        }
        scope.launch {
            try {
                playInternal(code)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to play FSK sound (code=$code)", e)
            } finally {
                isPlaying.set(false)
            }
        }
        return true
    }

    private suspend fun playInternal(code: Int) {
        // 信号生成はsin()を大量に呼ぶためバックグラウンドスレッドで行う
        val soundData = FskSignalGenerator.generate(code)
        if (boostVolume) {
            val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val targetVolume = (maxVolume * VOLUME_RATIO).roundToInt().coerceIn(0, maxVolume)
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVolume, 0)
        }
        val track =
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
                        .setSampleRate(FskSignalGenerator.SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(soundData.size)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
        try {
            val written = track.write(soundData, 0, soundData.size)
            if (written != soundData.size) {
                Log.e(TAG, "AudioTrack.write() returned $written for ${soundData.size} bytes (code=$code)")
                return
            }
            track.play()
            // 再生完了まで待つ。durationMsは推定値でしかなくオーディオHAL側の出力開始遅延を
            // 考慮していないため、安全マージンを載せて確実に再生完了してから次のplay()を
            // 受け付けるようにする。
            val durationMs = soundData.size / 2L * 1000L / FskSignalGenerator.SAMPLE_RATE
            delay(durationMs + PLAYBACK_MARGIN_MS)
        } finally {
            track.release()
        }
    }

    fun release() {
        scope.cancel()
    }

    private companion object {
        const val TAG = "FskPlayer"

        // 再生完了の推定に対する安全マージン。オーディオHAL側の出力開始遅延を吸収する。
        const val PLAYBACK_MARGIN_MS = 150L

        // 最大音量の何倍で送信するか。
        const val VOLUME_RATIO = 1.0
    }
}
