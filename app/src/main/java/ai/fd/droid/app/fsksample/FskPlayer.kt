package ai.fd.droid.app.fsksample

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.util.Log
import kotlinx.coroutines.CancellationException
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
 */
class FskPlayer(
    private val audioManager: AudioManager,
    private val boostVolume: Boolean = true,
) {
    private val playLock = Mutex()

    /**
     * codeを再生し、再生が終わるまで中断する。
     *
     * 再生した場合は true を返す。再生に失敗した場合もログを出して true を返す。
     * 既に再生中の場合は再生せずに false を返す。
     *
     * 呼び出し元のコルーチンがキャンセルされると、送信は途中で停止する。
     */
    suspend fun play(code: Int): Boolean {
        if (!playLock.tryLock()) {
            Log.d(TAG, "Ignored play(code=$code): another playback is in progress")
            return false
        }
        try {
            withContext(Dispatchers.IO) { playInternal(code) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to play FSK sound (code=$code)", e)
        } finally {
            playLock.unlock()
        }
        return true
    }

    private suspend fun playInternal(code: Int) {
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

    private companion object {
        const val TAG = "FskPlayer"

        // 再生完了の推定に対する安全マージン。オーディオHAL側の出力開始遅延を吸収する。
        const val PLAYBACK_MARGIN_MS = 150L

        // 最大音量の何倍で送信するか。
        const val VOLUME_RATIO = 1.0
    }
}
