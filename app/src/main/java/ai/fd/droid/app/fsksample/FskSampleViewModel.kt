package ai.fd.droid.app.fsksample

import android.app.Application
import android.media.AudioManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch

/**
 * [FskPlayer] を viewModelScope で動かす。画面回転などで Activity が再生成されても
 * 送信は途中で切れず、ViewModel が破棄されたときにだけキャンセルされる。
 */
class FskSampleViewModel(application: Application) : AndroidViewModel(application) {
    private val fskPlayer = FskPlayer(application.getSystemService(AudioManager::class.java))

    var message by mutableStateOf<String?>(null)
        private set

    fun send(code: Int) {
        viewModelScope.launch {
            message = if (fskPlayer.play(code)) null else "再生中です"
        }
    }
}
