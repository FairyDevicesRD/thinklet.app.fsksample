package ai.fd.droid.app.fsksample.fsk

/** [FskPlayer.play] の結果。 */
sealed interface FskPlayResult {
    /** 再生した。 */
    data object Played : FskPlayResult

    /** 既に再生中だったため、再生しなかった。 */
    data object Busy : FskPlayResult

    /** システム側の理由で再生できなかった。原因は [cause]。 */
    data class Failed(val cause: Exception) : FskPlayResult
}
