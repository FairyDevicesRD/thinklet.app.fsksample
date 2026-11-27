package ai.fd.droid.app.fsksample.fsk

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * code を FSK 変調した音声として再生する。
 *
 * code は受信側に送る 1 バイトの値 ([FskSignalGenerator.CODE_RANGE])。
 *
 * ## ライフサイクル
 * 解放が必要なリソースを保持しないため、生成した時点から使え、終端操作はない。[AudioTrack] は
 * [play] のたびに生成し、完了・失敗・キャンセルのいずれでも必ず解放する。どこで保持しても後始末は不要。
 * (static モードの AudioTrack を stop() 後に書き直して使い回す手順は端末依存の挙動に頼るため採らない。
 * 生成のコストは数十 ms で、1 回約 90 ms の信号に対して許容範囲。)
 *
 * 再生の寿命は呼び出し側のコルーチンに紐づく。[play] を実行中の scope がキャンセルされると再生は
 * その場で停止し、AudioTrack は解放される。Activity の再生成をまたいで送信を完了させたい場合は、
 * ViewModel のように再生成を生き延びる scope から呼ぶこと。
 *
 * ## 排他
 * 同時に行う再生は 1 つだけ。再生中に [play] が呼ばれた場合は待たずに [FskPlayResult.Busy] を返す。
 * FSK 信号は重ねて鳴らすと復調できないため、キューに積まず明示的に拒否する。
 *
 * ## 音量
 * [boostVolume] が `true` の場合、再生前にメディア音量 ([AudioManager.STREAM_MUSIC]) を最大にし、
 * 再生後に元の音量へ戻す。
 * 最大にできなかった場合も再生は行い、[FskPlayResult.PlayedBelowMaxVolume] で実際の音量を伝える。
 *
 * ## スレッド
 * [play] はどのディスパッチャからでも呼べる。ブロッキングする AudioTrack の操作は内部で
 * [Dispatchers.IO] に切り替えて行う。
 *
 * @param audioManager メディア音量の操作に使う。
 * @param boostVolume `true` なら再生前にメディア音量を最大にし、再生後に元の音量へ戻す。
 * @param config 送受信で一致させる信号のパラメータ。
 */
class FskPlayer(
    private val audioManager: AudioManager,
    private val boostVolume: Boolean = true,
    private val config: FskConfig = FskConfig(),
) {
    private val generator = FskSignalGenerator(config)

    /** [FskSignalGenerator.generate] は code だけで決まる純粋関数なので、code ごとに結果を使い回す。 */
    private val pcmCache = arrayOfNulls<ShortArray>(FskSignalGenerator.CODE_RANGE.count())

    /** 再生の排他。ロック中 = 再生中。 */
    private val playLock = Mutex()

    /**
     * [code] を FSK 変調して再生し、再生が終わるまで中断する。
     *
     * @param code 送信する値。[FskSignalGenerator.CODE_RANGE] の範囲内であること。
     * @return 再生の結果。環境要因の失敗は例外ではなく [FskPlayResult.Failed] で返す。
     * @throws IllegalArgumentException [code] が [FskSignalGenerator.CODE_RANGE] の範囲外。
     * @throws kotlinx.coroutines.CancellationException 呼び出し元のコルーチンがキャンセルされた。
     *   再生は停止され、AudioTrack は解放済み。
     */
    suspend fun play(code: Int): FskPlayResult {
        require(code in FskSignalGenerator.CODE_RANGE) {
            "code must be in ${FskSignalGenerator.CODE_RANGE} (was $code)"
        }
        if (!playLock.tryLock()) {
            return FskPlayResult.Busy
        }
        try {
            return withContext(Dispatchers.IO) { playExclusively(code) }
        } finally {
            playLock.unlock()
        }
    }

    private suspend fun playExclusively(code: Int): FskPlayResult {
        val pcm = pcmCache[code] ?: generator.generate(code).also { pcmCache[code] = it }
        val originalVolume = if (boostVolume) audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) else null
        val volume = if (boostVolume) maximizeMediaVolume() else null
        try {
            playOnce(pcm)?.let { return it }
        } finally {
            originalVolume?.let { audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, it, 0) }
        }
        return if (volume == null || volume.volume == volume.maxVolume) {
            FskPlayResult.Played
        } else {
            FskPlayResult.PlayedBelowMaxVolume(volume.volume, volume.maxVolume)
        }
    }

    private class MediaVolume(val volume: Int, val maxVolume: Int)

    /** メディア音量を最大にし、実際に反映された音量を返す。 */
    private fun maximizeMediaVolume(): MediaVolume {
        val stream = AudioManager.STREAM_MUSIC
        val maxVolume = audioManager.getStreamMaxVolume(stream)
        if (!audioManager.isVolumeFixed) {
            try {
                audioManager.setStreamVolume(stream, maxVolume, 0)
                if (audioManager.getStreamVolume(stream) != maxVolume) {
                    // 安全音量の制限で保留されると反映されない。FLAG_SHOW_UI を付けて設定し直し、
                    // 警告ダイアログを出してもらう (ユーザーが許可すれば次回から最大にできる)。
                    // 今回の再生は現在の音量で行う
                    audioManager.setStreamVolume(stream, maxVolume, AudioManager.FLAG_SHOW_UI)
                }
            } catch (e: SecurityException) {
                // おやすみモードなどで音量変更が禁止されている。送信は現在の音量で続行できる
                Log.w(TAG, "Could not change media volume; playing at the current volume", e)
            }
        }
        return MediaVolume(audioManager.getStreamVolume(stream), maxVolume)
    }

    /**
     * [pcm] を 1 回再生して最後まで待つ。
     *
     * @return 成功なら `null`。AudioTrack の生成・書き込み・再生開始に失敗したら [FskPlayResult.Failed]。
     */
    private suspend fun playOnce(pcm: ShortArray): FskPlayResult.Failed? {
        val track =
            try {
                createTrack()
            } catch (e: UnsupportedOperationException) {
                // Builder.build() は要求したフォーマットやバッファで出力を開けないときにこれを投げる
                return FskPlayResult.Failed(e)
            }
        try {
            val written = track.write(pcm, 0, pcm.size)
            if (written != pcm.size) {
                // 正の値なら部分書き込み、負の値なら AudioTrack.ERROR_* のエラーコード
                return FskPlayResult.Failed(
                    IllegalStateException("AudioTrack.write() returned $written for ${pcm.size} samples")
                )
            }
            awaitPlayback(track)
            return null
        } catch (e: IllegalStateException) {
            // 初期化されていないトラックへの write() / play() はこれを投げる
            return FskPlayResult.Failed(e)
        } finally {
            try {
                track.stop()
            } catch (e: IllegalStateException) {
                // play() 前に失敗した場合など、未開始のトラックの stop() はこれを投げる。解放が目的なので無視する
            }
            track.release()
        }
    }

    private fun createTrack(): AudioTrack =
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
            // 1 回の送信は固定長で短いので、全量を先に書き込む静的バッファで再生する
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(generator.sampleCount * Short.SIZE_BYTES)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()

    /**
     * 再生を開始し、再生ヘッドが末尾に到達するまで待つ。
     *
     * 完了検知は [AudioTrack.setNotificationMarkerPosition] のマーカー通知で行う。マーカーは再生位置が
     * 末尾に達した時点で発火する。
     *
     * 一部の端末では static モードの末尾マーカーが発火しないことが知られているため、理論上の再生時間に
     * [COMPLETION_TIMEOUT_MARGIN_MILLIS] を足した時間で待ちを打ち切る。打ち切った場合もデータは全量
     * 書き込み済みで再生時間は経過しているので、失敗ではなく完了として扱い、警告ログだけ出す。
     */
    private suspend fun awaitPlayback(track: AudioTrack) {
        val endReached = CompletableDeferred<Unit>()
        track.setPlaybackPositionUpdateListener(
            object : AudioTrack.OnPlaybackPositionUpdateListener {
                override fun onMarkerReached(track: AudioTrack) {
                    endReached.complete(Unit)
                }

                override fun onPeriodicNotification(track: AudioTrack) = Unit
            },
            // 通知スレッドはどこでもよいが、Dispatchers.IO のスレッドは Looper を持たないので明示する
            Handler(Looper.getMainLooper()),
        )
        val markerStatus = track.setNotificationMarkerPosition(generator.sampleCount)
        if (markerStatus != AudioTrack.SUCCESS) {
            Log.w(TAG, "setNotificationMarkerPosition() returned $markerStatus; relying on the timeout")
        }
        track.play()
        val timeoutMillis = generator.durationMillis + COMPLETION_TIMEOUT_MARGIN_MILLIS
        val signalled = withTimeoutOrNull(timeoutMillis) { endReached.await() } != null
        if (!signalled) {
            Log.w(TAG, "End-of-playback marker did not fire within $timeoutMillis ms; assuming playback finished")
        }
    }

    private companion object {
        const val TAG = "FskPlayer"

        /**
         * マーカー通知を待つ上限 = 理論上の再生時間 + この値。
         *
         * オーディオ HAL の出力開始遅延 (有線で数十 ms、Bluetooth A2DP で 200〜300 ms 程度) を十分に
         * 上回る値にしてある。完了判定には使わず、マーカーが来なかったときの打ち切りにだけ使う。
         */
        const val COMPLETION_TIMEOUT_MARGIN_MILLIS = 1_000L
    }
}
