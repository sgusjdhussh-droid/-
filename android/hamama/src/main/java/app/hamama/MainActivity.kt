package app.hamama

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.hamama.ui.HamamaTheme
import app.hamama.ui.IntroScreen
import app.hamama.ui.RoomScreen
import app.hamama.ui.RoomViewModel
import app.hamama.ui.UiState

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            HamamaTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    HamamaApp()
                }
            }
        }
    }
}

@Composable
private fun HamamaApp(vm: RoomViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()

    when (state.phase) {
        UiState.Phase.Booting -> BootSplash()
        UiState.Phase.Intro -> IntroScreen(
            lobby = state.lobby,
            busy = false,
            onEnter = vm::enter,
        )
        UiState.Phase.Room -> RoomScreen(
            state = state,
            onDraft = vm::onDraftChange,
            onSend = vm::onSend,
            onReact = vm::onReact,
            onReply = vm::onReply,
            onReport = vm::onReport,
            onRotate = vm::onRotateIdentity,
            onDismissNotice = vm::dismissNotice,
        )
        UiState.Phase.Failed -> Column(
            modifier = Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                state.notice?.text ?: "حصل خطأ في الاتصال.",
                style = MaterialTheme.typography.bodyLarge,
            )
            Spacer(Modifier.height(12.dp))
            TextButton(onClick = vm::enter) { Text("جرّب تاني") }
        }
    }
}

@Composable
private fun BootSplash() {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(16.dp))
        Text("حمامة", style = MaterialTheme.typography.titleLarge)
    }
}
