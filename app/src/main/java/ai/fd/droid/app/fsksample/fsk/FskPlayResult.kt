package ai.fd.droid.app.fsksample.fsk

/**
 * [FskPlayer.play] の結果。
 *
 * 再生できたかどうかと、受信側に届く振幅を左右する音量の状態を伝える。
 * code の範囲外のような呼び出し側のバグは結果ではなく [IllegalArgumentException] で返す。
 */
sealed interface FskPlayResult {
    /** 最後まで再生した。音量の引き上げが有効なら、メディア音量は最大だった。 */
    data object Played : FskPlayResult

    /**
     * 最後まで再生したが、メディア音量を最大にできなかった。
     *
     * 端末の音量が固定されている、安全音量の制限で保留された、ポリシーで上限が設けられている、
     * 音量変更が禁止されている、などの場合。受信側に十分な振幅かどうかは端末による。
     * 安全音量の制限による場合はシステムの警告ダイアログの表示を求めているので、
     * ユーザーが許可すれば次回からは [Played] になる。
     *
     * @property volume 再生時のメディア音量。
     * @property maxVolume 端末のメディア音量の最大値。
     */
    data class PlayedBelowMaxVolume(val volume: Int, val maxVolume: Int) : FskPlayResult

    /** 既に再生中だったため、再生しなかった。 */
    data object Busy : FskPlayResult

    /**
     * 音声出力の環境要因で再生できなかった。
     *
     * @property cause [android.media.AudioTrack] が投げた例外。要求したフォーマットで出力を開けない
     *   ([UnsupportedOperationException]) か、トラックが初期化されていない ([IllegalStateException])。
     */
    data class Failed(val cause: Exception) : FskPlayResult
}
