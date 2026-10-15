package ai.fd.droid.app.fsksample.fsk

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.HandlerThread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * code を FSK 変調した音声として再生するプレイヤー。
 *
 * code は受信側に送る 1 バイトの値 (0〜255)。
 *
 * 生成後いつでも [play] を呼べる。同じインスタンスで同時に再生できるのは 1 つだけで、
 * 再生中の呼び出しは拒否される。使い終わったら [close] で [AudioTrack] を解放する。
 * [close] の後も [play] を呼べる。
 *
 * [boostVolume] が `true` の場合、再生の間だけ [AudioManager.STREAM_MUSIC] の音量を最大にし、
 * 再生後に元の音量へ戻す。最大にできなかった場合は再生せずに [FskPlayResult.VolumeTooLow] を返す。
 * 端末の音量が固定されている場合は、音量を変えずに再生して [FskPlayResult.PlayedAtFixedVolume] を返す。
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

    /** 再生に使う [AudioTrack]。[playLock] を持っている間だけ読み書きする。 */
    private var track: AudioTrack? = null

    /**
     * [track] を作ったときの PCM の大きさ (バイト)。[config] は生成時に固定され、PCM の大きさは
     * code によらず変わらないので、[track] はこの大きさの PCM 専用として使い回す。
     * [playLock] を持っている間だけ読み書きする。
     */
    private var trackBufferSize = 0

    /**
     * [track] の再生位置の通知を受け取る専用スレッド。[track] と同時に作り、同時に止める。
     * [playLock] を持っている間だけ読み書きする。
     */
    private var callbackThread: HandlerThread? = null

    /**
     * [FskPlayResult.VolumeTooLow] を返したときの元の音量。ユーザーが警告ダイアログで許可すると、
     * システムが音量を最大にするので、次に送信できたときはこの値に戻す。
     * [playLock] を持っている間だけ読み書きする。
     */
    private var volumeToRestore: Int? = null

    /** 再生中に [close] が呼ばれたことを、再生の終わりに伝える。 */
    private val closeRequested = AtomicBoolean(false)

    /**
     * [code] を FSK 変調して再生し、再生が終わるまで中断する。
     *
     * [code] は 0〜255 で、範囲外の場合は [IllegalArgumentException] を投げる。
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
     * [AudioTrack] を解放する。再生中に呼ばれた場合は、再生が終わったときに解放する。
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
        callbackThread?.quitSafely()
        callbackThread = null
    }

    private suspend fun playInternal(code: Int): FskPlayResult {
        val soundData = generator.generate(code)
        if (!boostVolume) {
            return playSound(soundData)
        }
        if (audioManager.isVolumeFixed) {
            return when (val result = playSound(soundData)) {
                FskPlayResult.Played -> FskPlayResult.PlayedAtFixedVolume
                else -> result
            }
        }
        val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val originalVolume = volumeToRestore ?: audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        try {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, maxVolume, 0)
            if (audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) != maxVolume) {
                // 安全音量の制限で保留された場合は反映されない。
                // FLAG_SHOW_UI を付けて設定し直し、安全音量の警告ダイアログを出してもらう。
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, maxVolume, AudioManager.FLAG_SHOW_UI)
                volumeToRestore = originalVolume
                return FskPlayResult.VolumeTooLow
            }
        } catch (e: SecurityException) {
            return FskPlayResult.Failed(e)
        }
        volumeToRestore = null
        try {
            return playSound(soundData)
        } finally {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, originalVolume, 0)
        }
    }

    private suspend fun playSound(soundData: ByteArray): FskPlayResult {
        val audioTrack =
            track
                ?: try {
                    createTrack(soundData.size).also {
                        track = it
                        trackBufferSize = soundData.size
                        callbackThread = HandlerThread("FskMarker").apply { start() }
                    }
                } catch (e: UnsupportedOperationException) {
                    return FskPlayResult.Failed(e)
                }
        check(soundData.size == trackBufferSize) {
            "PCM size changed from $trackBufferSize to ${soundData.size} bytes"
        }
        val totalFrames = soundData.size / BYTES_PER_FRAME
        val endReached = CompletableDeferred<Unit>()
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
            // 最後のフレームまで再生したら通知を受ける。マーカーは再生のたびに設定し直す。
            audioTrack.setPlaybackPositionUpdateListener(
                object : AudioTrack.OnPlaybackPositionUpdateListener {
                    override fun onMarkerReached(track: AudioTrack) {
                        endReached.complete(Unit)
                    }

                    override fun onPeriodicNotification(track: AudioTrack) = Unit
                },
                Handler(checkNotNull(callbackThread).looper),
            )
            val markerSet = audioTrack.setNotificationMarkerPosition(totalFrames)
            if (markerSet != AudioTrack.SUCCESS) {
                discardTrack()
                return FskPlayResult.Failed(
                    IllegalStateException("AudioTrack.setNotificationMarkerPosition() returned $markerSet")
                )
            }
            audioTrack.play()
        } catch (e: IllegalStateException) {
            discardTrack()
            return FskPlayResult.Failed(e)
        }
        // 通知が来ない場合に備えた待ち時間の上限。
        val timeoutMs = totalFrames * 1000L / config.sampleRate + COMPLETION_TIMEOUT_MARGIN_MS
        val completed =
            try {
                withTimeoutOrNull(timeoutMs) { endReached.await() } != null
            } finally {
                // 完了・タイムアウト・キャンセルのどの場合も、通知を外して再生を止める。
                audioTrack.setPlaybackPositionUpdateListener(null)
                try {
                    audioTrack.stop()
                } catch (e: IllegalStateException) {
                    discardTrack()
                }
            }
        if (!completed) {
            discardTrack()
            return FskPlayResult.Failed(
                TimeoutException("playback did not reach the end within $timeoutMs ms")
            )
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
        /** PCM 16bit モノラルの 1 フレームのバイト数。 */
        const val BYTES_PER_FRAME = 2

        /** 通知を待つ時間の上限 = 再生時間 + この値。通知が来ない場合に [play] が返らなくなるのを防ぐ。 */
        const val COMPLETION_TIMEOUT_MARGIN_MS = 1_000L
    }
}
