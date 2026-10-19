package ai.fd.droid.app.fsksample

import ai.fd.droid.app.fsksample.FskSampleViewModel.SendState
import ai.fd.droid.app.fsksample.fsk.FskPlayResult
import ai.fd.droid.app.fsksample.fsk.FskPlayer
import android.media.AudioManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory

class MainActivity : ComponentActivity() {
    private val viewModel: FskSampleViewModel by viewModels {
        viewModelFactory {
            initializer {
                val application = checkNotNull(this[APPLICATION_KEY])
                val audioManager = checkNotNull(application.getSystemService(AudioManager::class.java))
                FskSampleViewModel(FskPlayer(audioManager))
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    val state by viewModel.state.collectAsStateWithLifecycle()
                    FskSampleScreen(state = state, onSend = viewModel::send)
                }
            }
        }
    }
}

@Composable
private fun FskSampleScreen(state: SendState, onSend: (Int) -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Text("FSK送信サンプル (code 1-4)")
        (1..4).forEach { code ->
            Button(onClick = { onSend(code) }, enabled = state !is SendState.Sending) {
                Text("Send code=$code")
            }
        }
        statusText(state)?.let { Text(it) }
    }
}

private fun statusText(state: SendState): String? =
    when (state) {
        SendState.Idle -> null
        is SendState.Sending -> "送信中 (code=${state.code})"
        is SendState.Sent ->
            when (val result = state.result) {
                FskPlayResult.Played -> "送信しました (code=${state.code})"
                is FskPlayResult.PlayedBelowMaxVolume ->
                    "送信しました (code=${state.code})。ただしメディア音量を最大にできませんでした " +
                        "(${result.volume}/${result.maxVolume})。音量の警告が表示された場合は許可してください"
                FskPlayResult.Busy -> "再生中です"
                is FskPlayResult.Failed -> "送信に失敗しました: ${result.cause.message}"
            }
    }
