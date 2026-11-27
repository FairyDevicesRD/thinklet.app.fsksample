package ai.fd.droid.app.fsksample

import ai.fd.droid.app.fsksample.fsk.FskPlayResult
import ai.fd.droid.app.fsksample.fsk.FskPlayer
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * FSK 送信画面の状態を持つ ViewModel。
 *
 * [send] で code の送信を開始し、進行と結果を [state] に反映する。送信は画面の再生成をまたいで継続し、
 * この ViewModel が破棄されたときに中断される。
 *
 * @param fskPlayer 送信に使うプレイヤー。解放が必要なリソースを持たないため、この ViewModel での後始末はない。
 */
class FskSampleViewModel(private val fskPlayer: FskPlayer) : ViewModel() {

    /** 送信の進行状態。 */
    sealed interface SendState {
        /** まだ送信していないか、前回の結果を表示し終えた。 */
        data object Idle : SendState

        /** [code] を送信中。 */
        data class Sending(val code: Int) : SendState

        /** [code] の送信が終わり、結果は [result]。 */
        data class Sent(val code: Int, val result: FskPlayResult) : SendState
    }

    private val _state = MutableStateFlow<SendState>(SendState.Idle)

    /** 直近の送信の進行状態。 */
    val state: StateFlow<SendState> = _state.asStateFlow()

    /**
     * [code] を送信する。非同期で、呼び出しは即座に戻る。進行と結果は [state] に反映される。
     *
     * 送信中に呼ばれた場合は何もしない ([state] は進行中のまま)。
     *
     * @param code 送信する値 (0〜255)。
     */
    fun send(code: Int) {
        if (_state.value is SendState.Sending) {
            return
        }
        _state.value = SendState.Sending(code)
        viewModelScope.launch {
            val result = fskPlayer.play(code)
            when (result) {
                is FskPlayResult.Failed -> Log.e(TAG, "Failed to send code=$code", result.cause)
                is FskPlayResult.PlayedBelowMaxVolume ->
                    Log.w(TAG, "Sent code=$code at volume ${result.volume}/${result.maxVolume}")
                FskPlayResult.Played, FskPlayResult.Busy -> Unit
            }
            _state.value = SendState.Sent(code, result)
        }
    }

    private companion object {
        const val TAG = "FskSampleViewModel"
    }
}
