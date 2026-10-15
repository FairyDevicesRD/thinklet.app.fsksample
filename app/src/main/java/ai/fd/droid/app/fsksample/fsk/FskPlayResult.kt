package ai.fd.droid.app.fsksample.fsk

/** [FskPlayer.play] の結果。 */
sealed interface FskPlayResult {
    /** 再生した。 */
    data object Played : FskPlayResult

    /**
     * 再生した。ただし端末の音量が固定されているため、メディア音量を最大にできなかった。
     * 出力が受信に十分な音量かどうかは端末によって異なる。
     */
    data object PlayedAtFixedVolume : FskPlayResult

    /** 既に再生中だったため、再生しなかった。 */
    data object Busy : FskPlayResult

    /**
     * メディア音量を最大にできなかったため、再生しなかった。安全音量の制限による場合は、
     * 警告ダイアログの表示をシステムに求める。ユーザーが許可した後に呼び直せば再生できる。
     */
    data object VolumeTooLow : FskPlayResult

    /** システム側の理由で再生できなかった。原因は [cause]。 */
    data class Failed(val cause: Exception) : FskPlayResult
}
