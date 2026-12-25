package app.phoneapps.calls.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import app.phoneapps.calls.Graph
import app.phoneapps.calls.smart.Numbers
import app.phoneapps.calls.ui.theme.AppTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * «Перезвонить» из уведомления: только окно отсчёта поверх текущего экрана. Не экспортирована: другое приложение
 * не может начать через неё звонок.
 */
class CallPauseActivity : ComponentActivity() {
    companion object {
        private const val EXTRA_NUMBER = "number"
        fun intent(ctx: Context, number: String): Intent = Intent(ctx, CallPauseActivity::class.java)
            .putExtra(EXTRA_NUMBER, number).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) call(intent)
        setContent {
            val s by Graph.settingsState.collectAsStateWithLifecycle()
            AppTheme(s) { CallPauseDialog(own = true) }
        }
        // Отменили или набрали — окно больше не нужно.
        lifecycleScope.launch { CallPause.state.first { it?.own != true }; finish() }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); call(intent) }

    private fun call(i: Intent) { i.getStringExtra(EXTRA_NUMBER)?.let(Numbers::callable)?.let { requestCall(this, it, own = true) } }

    override fun onStop() { if (!isChangingConfigurations) CallPause.leave(own = true); super.onStop() }
}
