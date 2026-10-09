package ai.fd.droid.app.fsksample.fsk

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * codeをFSK変調した音声として再生するプレイヤー。
 *
 * 生成後いつでも [play] を呼べる。同じインスタンスで同時に再生できるのは1つだけで、
 * 再生中の呼び出しは拒否される。使い終わったら [close] で AudioTrack を解放する。
 * [close] の後も [play] を呼べる。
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
) : AutoCloseable {
    private val playLock = Mutex()
    private val generator = FskSignalGenerator(config)

    // 以下の2つは playLock を持っている間だけ読み書きする。
    private var track: AudioTrack? = null

    // track を作ったときの PCM の大きさ(バイト)。config は生成時に固定され、PCM の大きさは
    // code によらず変わらないので、track はこの大きさの PCM 専用として使い回す。
    private var trackBufferSize = 0

    // 再生中に close() が呼ばれたことを、再生の終わりに伝える。
    private val closeRequested = AtomicBoolean(false)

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
            releaseIfCloseRequested()
        }
    }

    /**
     * AudioTrack を解放する。再生中に呼ばれた場合は、再生が終わったときに解放する。
     */
    override fun close() {
        closeRequested.set(true)
        releaseIfCloseRequested()
    }

    private fun releaseIfCloseRequested() {
        if (closeRequested.get() && playLock.tryLock()) {
            try {
                discardTrack()
                closeRequested.set(false)
            } finally {
                playLock.unlock()
            }
        }
    }

    private fun discardTrack() {
        track?.release()
        track = null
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
        val audioTrack =
            track
                ?: try {
                    createTrack(soundData.size).also {
                        track = it
                        trackBufferSize = soundData.size
                    }
                } catch (e: UnsupportedOperationException) {
                    return FskPlayResult.Failed(e)
                }
        check(soundData.size == trackBufferSize) {
            "PCM size changed from $trackBufferSize to ${soundData.size} bytes"
        }
        try {
            // 前回の再生は finally で止めているので、ここでは止まっているか作ったばかり。
            // データを入れ替え、再生位置を先頭に戻してから再生する。
            val written = audioTrack.write(soundData, 0, soundData.size)
            if (written != soundData.size) {
                discardTrack()
                return FskPlayResult.Failed(
                    IllegalStateException("AudioTrack.write() returned $written for ${soundData.size} bytes")
                )
            }
            val reloaded = audioTrack.reloadStaticData()
            if (reloaded != AudioTrack.SUCCESS) {
                discardTrack()
                return FskPlayResult.Failed(
                    IllegalStateException("AudioTrack.reloadStaticData() returned $reloaded")
                )
            }
            audioTrack.play()
        } catch (e: IllegalStateException) {
            discardTrack()
            return FskPlayResult.Failed(e)
        }
        try {
            // 再生完了まで待つ。durationMsは推定値でしかなくオーディオHAL側の出力開始遅延を
            // 考慮していないため、安全マージンを載せて確実に再生完了してから次のplay()を
            // 受け付けるようにする。
            val durationMs = soundData.size / 2L * 1000L / config.sampleRate
            delay(durationMs + PLAYBACK_MARGIN_MS)
        } finally {
            // キャンセルされた場合は、ここで音を止める。
            try {
                audioTrack.stop()
            } catch (e: IllegalStateException) {
                discardTrack()
            }
        }
        return FskPlayResult.Played
    }

    private fun createTrack(bufferSizeInBytes: Int): AudioTrack =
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
            .setBufferSizeInBytes(bufferSizeInBytes)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()

    private companion object {
        // 再生完了の推定に対する安全マージン。オーディオHAL側の出力開始遅延を吸収する。
        const val PLAYBACK_MARGIN_MS = 150L

        // 最大音量の何倍で送信するか。
        const val VOLUME_RATIO = 1.0
    }
}
