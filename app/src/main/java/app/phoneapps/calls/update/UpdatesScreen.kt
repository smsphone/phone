package app.phoneapps.calls.update

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

/** Настройки → «Обновления»: новые версии «Телефона» из релизов его открытого репозитория. */
@Composable
internal fun UpdatesScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val st by Updater.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    var canInstall by remember { mutableStateOf(Updater.canInstall()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { canInstall = Updater.canInstall() }
    LaunchedEffect(Unit) { if (Updater.configured && System.currentTimeMillis() - st.lastCheck > 10 * 60_000) Updater.check() }
    BackHandler { onBack() }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Назад") }
                Text("Обновления", style = MaterialTheme.typography.titleLarge)
            }
            Hint("Новые версии «${Updater.LABEL}» берутся из релизов открытого репозитория на GitHub. Перед установкой проверяются контрольная сумма и подпись: поставить можно только APK, подписанный тем же ключом.")
        }
        item { ListItem(headlineContent = { Text("Установлено") }, supportingContent = { Text(Updater.installedName()) }, leadingContent = { Icon(Icons.Outlined.PhoneAndroid, null) }) }
        if (!Updater.configured) item { Hint("В этой сборке не указан репозиторий обновлений (updateRepo в gradle.properties).") }
        else {
            item {
                val u = st.available
                Surface(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth(), shape = MaterialTheme.shapes.large,
                    color = if (u != null) cs.primaryContainer else cs.surfaceContainerHigh) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        when {
                            st.checking -> Text("Проверка…", style = MaterialTheme.typography.titleMedium)
                            u != null -> {
                                Text("Доступно обновление", style = MaterialTheme.typography.titleMedium)
                                Text("${Updater.installedName()} → ${u.versionName}  (${u.size / 1_048_576} МБ)")
                            }
                            st.error == null -> Text("Установлена последняя версия", style = MaterialTheme.typography.titleMedium)
                            else -> {}
                        }
                        st.error?.let { Text(it, color = cs.error) }
                        if (st.error == Updater.NO_NETWORK) Button(onClick = {
                            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName)))
                        }) { Text("Открыть настройки приложения") }
                        st.installing?.let { Text(it); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                        Text("Проверено: " + ago(st.lastCheck), style = MaterialTheme.typography.bodySmall)
                    }
                }
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(enabled = !st.checking && st.installing == null, onClick = { scope.launch { Updater.check() } }) { Text("Проверить") }
                    if (u != null) Button(enabled = st.installing == null, onClick = {
                        if (!canInstall) ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName)))
                        else scope.launch { Updater.install() }
                    }) { Text(if (canInstall) "Обновить" else "Разрешить установку") }
                }
                if (!canInstall) Hint("Чтобы «${Updater.LABEL}» мог ставить свои обновления, один раз разрешите ему «Установку неизвестных приложений».")
            }
            st.notes?.let { n -> item { Head("Что нового" + (st.release?.let { " · $it" } ?: ""), Icons.Outlined.NewReleases); Hint(n.take(2000)) } }
            item { Head("Автоматически", Icons.Outlined.Autorenew) }
            item {
                Toggle("Проверять и ставить сами", "Раз в 12 часов. Первое обновление Android попросит подтвердить, дальше обновления ставятся без вопросов (Android 12+).", st.auto) { Updater.setAuto(it) }
                Toggle("Только по Wi‑Fi", null, st.wifiOnly) { Updater.setWifiOnly(it) }
                ListItem(headlineContent = { Text("Репозиторий") }, supportingContent = { Text(Updater.repoUrl) },
                    leadingContent = { Icon(Icons.Outlined.Code, null) },
                    modifier = Modifier.clickable { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updater.repoUrl))) } })
            }
        }
    }
}

@Composable
private fun Head(t: String, icon: ImageVector) = Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
    Spacer(Modifier.width(8.dp))
    Text(t, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun Hint(t: String) = Text(t, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))

@Composable
private fun Toggle(title: String, sub: String?, v: Boolean, on: (Boolean) -> Unit) = ListItem(
    headlineContent = { Text(title) }, supportingContent = sub?.let { { Text(it) } },
    trailingContent = { Switch(checked = v, onCheckedChange = on) })

private fun ago(t: Long) = if (t <= 0) "никогда" else DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
