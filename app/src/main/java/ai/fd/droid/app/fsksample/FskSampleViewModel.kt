package ai.fd.droid.app.fsksample

import ai.fd.droid.app.fsksample.fsk.FskPlayResult
import ai.fd.droid.app.fsksample.fsk.FskPlayer
import android.app.Application
import android.media.AudioManager
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch

/**
 * [FskPlayer] を [viewModelScope] で動かす。画面回転などで Activity が再生成されても
 * 送信は途中で切れず、ViewModel が破棄されたときにだけキャンセルされる。
 */
class FskSampleViewModel(application: Application) : AndroidViewModel(application) {
    private val fskPlayer = FskPlayer(application.getSystemService(AudioManager::class.java))

    init {
        addCloseable(fskPlayer)
    }

    var message by mutableStateOf<String?>(null)
        private set

    fun send(code: Int) {
        viewModelScope.launch {
            message =
                when (val result = fskPlayer.play(code)) {
                    FskPlayResult.Played -> null
                    FskPlayResult.PlayedAtFixedVolume -> {
                        Log.w(TAG, "Played at fixed volume; media volume could not be raised (code=$code)")
                        "送信しました。ただし端末の音量が固定されているため、最大音量にできませんでした"
                    }
                    FskPlayResult.Busy -> "再生中です"
                    FskPlayResult.VolumeTooLow -> {
                        Log.w(TAG, "Media volume could not be raised to max (code=$code)")
                        "音量を最大にできませんでした。警告が表示されたら許可して、もう一度送信してください"
                    }
                    is FskPlayResult.Failed -> {
                        Log.e(TAG, "Failed to play FSK sound (code=$code)", result.cause)
                        "送信に失敗しました"
                    }
                }
        }
    }

    private companion object {
        const val TAG = "FskSampleViewModel"
    }
}
