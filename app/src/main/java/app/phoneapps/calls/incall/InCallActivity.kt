package app.phoneapps.calls.incall

import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.FiberManualRecord
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.automirrored.outlined.CallMerge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.material.icons.outlined.AddIcCall
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material.icons.outlined.SwapCalls
import androidx.compose.material.icons.outlined.VisibilityOff
import app.phoneapps.calls.smart.Numbers
import app.phoneapps.calls.ui.rememberLook
import android.media.ToneGenerator
import android.os.Bundle
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.VideoProfile
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Dialpad
import androidx.compose.material.icons.outlined.GppBad
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PhoneInTalk
import androidx.compose.material.icons.outlined.VolumeOff
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.phoneapps.calls.Graph
import app.phoneapps.calls.record.CallRecorder
import app.phoneapps.calls.record.RecPhase
import app.phoneapps.calls.record.RecordFormat
import app.phoneapps.calls.ui.Avatar
import app.phoneapps.calls.ui.Dialpad
import app.phoneapps.calls.ui.FactsList
import app.phoneapps.calls.ui.theme.AppTheme
import kotlinx.coroutines.delay

class InCallActivity : ComponentActivity() {
    companion object {
        /** Пример экрана без настоящего звонка (Настройки → «Примеры экрана звонка»). */
        const val EXTRA_DEMO = "demo"
    }
    private var tones: ToneGenerator? = null
    private var demo = -1

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); CallState.answerFrom(this, intent) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true); setTurnScreenOn(true)
        enableEdgeToEdge()
        tones = runCatching { ToneGenerator(AudioManager.STREAM_DTMF, 70) }.getOrNull()
        if (savedInstanceState == null) CallState.answerFrom(this, intent)
        demo = intent.getIntExtra(EXTRA_DEMO, -1)
        if (demo >= 0 && savedInstanceState == null) Demo.start(this, demo)
        setContent {
            val s by Graph.settingsState.collectAsStateWithLifecycle()
            val calls by (if (demo >= 0) Demo.calls else CallState.calls).collectAsStateWithLifecycle()
            AppTheme(s) {
                val c = calls.firstOrNull { it.state == Call.STATE_RINGING } ?: calls.firstOrNull { it.state == Call.STATE_ACTIVE } ?: calls.firstOrNull()
                var last by remember { mutableStateOf<UiCall?>(null) }
                if (c != null) last = c
                LaunchedEffect(c == null) { if (c == null) { delay(1500); if (CallState.calls.value.isEmpty()) finish() } }
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerLowest) {
                    if (c != null) CallScreen(c, calls.filter { it.call != c.call && it.state != Call.STATE_DISCONNECTED }) { d -> tones?.startTone(toneFor(d), 120); c.call?.playDtmfTone(d); c.call?.stopDtmfTone() }
                    else Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        last?.let { Avatar(it.info, 96.dp); Spacer(Modifier.height(16.dp)); Text(it.info.title, style = MaterialTheme.typography.headlineSmall)
                            it.info.nameNote?.let { n -> Text(n, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.error) }
                            Text(it.info.technical, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Spacer(Modifier.height(12.dp))
                        Text("Звонок завершён" + (last?.let { l -> l.call?.details?.disconnectCause?.let { dc -> endReason(dc.code) } } ?: ""), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }

    override fun onDestroy() { tones?.release(); super.onDestroy() }

    private fun toneFor(d: Char) = when (d) {
        in '0'..'9' -> ToneGenerator.TONE_DTMF_0 + (d - '0'); '*' -> ToneGenerator.TONE_DTMF_S; '#' -> ToneGenerator.TONE_DTMF_P; else -> ToneGenerator.TONE_DTMF_0
    }
}

private fun stateText(c: UiCall) = if (c.ending) "Отмена вызова…" else when (c.state) {
    Call.STATE_RINGING -> if (c.silent) "Тихий входящий" else "Входящий звонок"
    Call.STATE_DIALING, Call.STATE_CONNECTING -> "Вызов…"
    Call.STATE_ACTIVE -> null
    Call.STATE_HOLDING -> "На удержании"
    Call.STATE_DISCONNECTING, Call.STATE_DISCONNECTED -> "Завершение…"
    Call.STATE_SELECT_PHONE_ACCOUNT -> "Выбор SIM…"
    else -> ""
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CallScreen(c: UiCall, others: List<UiCall>, onDigit: (Char) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val audio by CallState.audio.collectAsStateWithLifecycle()
    var keypad by remember(c.call) { mutableStateOf(false) }
    var facts by remember(c.call) { mutableStateOf(false) }
    var typed by remember(c.call) { mutableStateOf("") }
    var routeMenu by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var quality by remember { mutableStateOf(false) }
    var fraudAsk by remember { mutableStateOf(false) }
    var noteEdit by remember { mutableStateOf(false) }
    val noteKey = if (c.info.withheld) "" else Numbers.key(c.info.raw)
    var note by remember(noteKey) { mutableStateOf(CallNotes.get(ctx, noteKey)) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // Экран заблокирован: текст заметки скрыт, правка заметки и «Завершить и заглушить» — только после разблокировки.
    val km = ctx.getSystemService(android.app.KeyguardManager::class.java)
    var locked by remember { mutableStateOf(km?.isKeyguardLocked == true) }
    fun unlocked(action: () -> Unit) {
        if (km?.isKeyguardLocked != true) { locked = false; action(); return }
        val activity = ctx.findActivity() ?: return
        km.requestDismissKeyguard(activity, object : android.app.KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() { locked = false; action() }
        })
    }
    LaunchedEffect(c.state) {
        while (true) {
            now = System.currentTimeMillis()
            locked = km?.isKeyguardLocked == true
            if (locked) noteEdit = false
            delay(1000)
        }
    }

    // Фон — мягкий градиент в цвет контакта (своё оформление) или в цвет темы; подделка под банк — красноватый.
    val look = if (c.info.withheld) null else rememberLook(Numbers.key(c.info.raw))
    val pal = listOf(cs.primaryContainer, cs.secondaryContainer, cs.tertiaryContainer)
    val accent = when {
        c.info.lookalikeOf != null -> cs.errorContainer
        look?.color != null -> Color(look.color)
        else -> pal[(c.info.raw.hashCode() and 0x7fffffff) % pal.size]
    }
    val waiting = c.state == Call.STATE_RINGING || c.state == Call.STATE_DIALING || c.state == Call.STATE_CONNECTING
    Box(Modifier.fillMaxSize().background(cs.surfaceContainerLowest)) {
    CallBackdrop(c, look, waiting)
    // Крупный шрифт или масштаб экрана, невысокий экран: без большой аватарки и с меньшими отступами,
    // а сведения о звонке прокручиваются — кнопки снизу и «Завершить» всегда целиком на экране.
    val compact = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 680 || androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.5f
    Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 24.dp, vertical = if (compact) 8.dp else 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        if (others.isNotEmpty()) OtherCalls(others)
        Spacer(Modifier.height(if (keypad || compact) 8.dp else 28.dp))
        val active = c.state == Call.STATE_ACTIVE && c.connectedAt > 0
        AnimatedContent(stateText(c) ?: "Разговор", transitionSpec = { (fadeIn(tween(250)) + slideInVertically { it / 2 }) togetherWith fadeOut(tween(150)) }, label = "state") { s ->
            Text(s, style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
        }
        // Больше одной SIM: на какую звонят или с какой звоним.
        c.sim?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = cs.primary) }
        if (active) Text(fmt(now - c.connectedAt), style = MaterialTheme.typography.titleLarge, color = cs.onSurface)
        // Что даёт сеть: HD-голос, VoLTE, Wi‑Fi или 2G/3G. Касание — подробности и что улучшит звук.
        if (active && c.call != null) qualityText(c)?.let { q ->
            Text(q, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { quality = true }.padding(horizontal = 8.dp, vertical = 2.dp))
        }
        if (active && c.call != null) RecordChip(c, now)
        Spacer(Modifier.height(if (keypad || compact) 8.dp else 24.dp))
        if (!keypad && !compact) { PulsingAvatar(c, waiting); Spacer(Modifier.height(20.dp)) }
        Text(c.info.title, style = if (keypad) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center, maxLines = 2)
        // Имя из подписи сети, Telegram или YACB задал сам звонящий: пометка сразу под ним.
        c.info.nameNote?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = cs.error, textAlign = TextAlign.Center) }
        // Конференция: вместо номера — её участники.
        if (c.members.isNotEmpty()) Text(c.members.joinToString(", "), style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
        // Полный номер и метка всегда видны под названием.
        else c.info.subtitle(withNote = false).takeIf { it.isNotBlank() }?.let { sub -> SelectionContainer {
            Text(sub, style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
        } }
        if (!keypad) {
            Spacer(Modifier.height(10.dp))
            TrustChips(c, locked)
            // Своя заметка к номеру — видна при каждом звонке с него.
            if (note.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Surface(color = cs.tertiaryContainer, contentColor = cs.onTertiaryContainer, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { unlocked { noteEdit = true } }) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (locked) Icons.Outlined.Lock else Icons.Outlined.EditNote, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
                        Text(if (locked) "Есть заметка. Разблокируйте телефон, чтобы её увидеть" else note, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                }
            }
            TextButton(onClick = { facts = !facts }) {
                Icon(Icons.Outlined.Info, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(if (facts) "Скрыть подробности" else "Подробнее о номере")
            }
            if (facts) Surface(color = cs.surfaceContainerHigh, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                Box(Modifier.padding(16.dp)) { FactsList(c.info.facts(lockScreen = locked)) }
            }
            if (c.info.lookalikeOf != null) Warning(cs.errorContainer, cs.onErrorContainer,
                "Номер только похож на номер банка «${c.info.lookalikeOf}». Банк не спрашивает коды и не просит переводить деньги.")
            else if (c.info.bank != null && c.info.contactName == null && c.state == Call.STATE_RINGING) Warning(cs.surfaceContainerHigh, cs.onSurface,
                "Номер совпадает со справочником банка, но номер на экране можно подделать. Не называйте коды из SMS.")
            else if (c.info.bank != null && c.info.contactName == null && c.state == Call.STATE_ACTIVE) Warning(cs.surfaceContainerHigh, cs.onSurface,
                "Банк не просит коды из SMS, пароли и переводы «на безопасный счёт». Сомневаетесь — положите трубку и позвоните по номеру с карты.")
        }
        }
        if (keypad && c.state != Call.STATE_RINGING) {
            Text(typed.ifEmpty { " " }, style = MaterialTheme.typography.headlineMedium, maxLines = 1)
            Dialpad(Modifier.padding(vertical = 8.dp)) { d -> typed += d; onDigit(d) }
        }
        // Появление кнопок снизу и плавная смена «входящий → разговор».
        var shown by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { shown = true }
        AnimatedVisibility(shown, enter = fadeIn(tween(400)) + slideInVertically(tween(450)) { it / 3 }) {
        AnimatedContent(c.state == Call.STATE_RINGING, transitionSpec = { (fadeIn(tween(300)) + scaleIn(initialScale = 0.92f)) togetherWith fadeOut(tween(200)) }, label = "actions") { ringing ->
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (ringing) {
            // «Ответить» крупнее и выше «Отклонить» и срабатывает в момент касания — чтобы успеть быстро.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.Bottom) {
                RoundAction(Icons.Filled.CallEnd, "Отклонить", END_RED, Color.White, size = 72.dp) { c.doReject() }
                RoundAction(Icons.Filled.Call, "Ответить", ANSWER_GREEN, Color.White, pulse = true, size = 92.dp, onPress = true,
                    modifier = Modifier.offset(y = (-28).dp)) { c.doAnswer() }
            }
            if (!c.info.withheld) {
                Spacer(Modifier.height(12.dp))
                FilledTonalButton(onClick = {
                    c.doReject()
                    if (c.call != null) runCatching { ctx.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + c.info.raw)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }) { Icon(Icons.Outlined.Sms, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Отклонить и написать") }
            }
        } else {
            val speaker = audio.route == CallAudioState.ROUTE_SPEAKER
            val btRoute = audio.route == CallAudioState.ROUTE_BLUETOOTH
            val bt = audio.supported and CallAudioState.ROUTE_BLUETOOTH != 0
            val canTalk = c.state == Call.STATE_ACTIVE || c.state == Call.STATE_HOLDING
            val held = others.firstOrNull { it.state == Call.STATE_HOLDING }
            val eps by CallState.endpoints.collectAsStateWithLifecycle()
            val ep by CallState.endpoint.collectAsStateWithLifecycle()
            // На Android 14+ знаем все устройства по именам; меню нужно, если их больше двух (телефон и динамик).
            val menuRoutes = eps.size > 2 || (eps.isEmpty() && bt)
            val epBt = ep?.type == Endpoint.BLUETOOTH || ep?.type == Endpoint.WIRED
            val unknown = c.info.contactName == null && !c.info.withheld
            // Номер из справочника банка не глушим из звонка: так легко заглушить настоящий банк.
            val canFlag = unknown && (c.info.bank == null || c.info.lookalikeOf != null)
            val controls: @Composable () -> Unit = {
            // Две строки по три кнопки: шесть кнопок помещаются и при крупном шрифте.
            Row(Modifier.fillMaxWidth()) {
                Cell { Toggle(if (audio.muted) Icons.Outlined.MicOff else Icons.Outlined.Mic, if (audio.muted) "Без звука" else "Микрофон", audio.muted) { CallState.mute(!audio.muted) } }
                Cell { Toggle(Icons.Outlined.Dialpad, "Клавиатура", keypad) { keypad = !keypad } }
                Cell { Box {
                    val soundLabel = when {
                        ep != null && ep!!.type != Endpoint.EARPIECE -> ep!!.label
                        btRoute -> audio.btName ?: "Bluetooth"
                        menuRoutes -> "Звук"
                        else -> "Динамик"
                    }
                    val soundIcon = when {
                        epBt && ep?.type == Endpoint.WIRED -> Icons.Outlined.Headphones
                        epBt || btRoute -> Icons.Outlined.Bluetooth
                        else -> Icons.Outlined.VolumeUp
                    }
                    Toggle(soundIcon, soundLabel, speaker || btRoute || (ep != null && ep!!.type != Endpoint.EARPIECE)) {
                        if (menuRoutes) routeMenu = true
                        else CallState.route(if (speaker) CallAudioState.ROUTE_WIRED_OR_EARPIECE else CallAudioState.ROUTE_SPEAKER)
                    }
                    DropdownMenu(routeMenu, { routeMenu = false }) {
                        if (eps.isNotEmpty()) for (e in eps) DropdownMenuItem(text = { Text(e.label) },
                            leadingIcon = { Icon(when (e.type) { Endpoint.SPEAKER -> Icons.Outlined.VolumeUp; Endpoint.BLUETOOTH -> Icons.Outlined.Bluetooth
                                Endpoint.WIRED -> Icons.Outlined.Headphones; Endpoint.STREAMING -> Icons.Outlined.Cast; else -> Icons.Outlined.PhoneInTalk }, null) },
                            trailingIcon = { if (ep?.raw == e.raw || (ep?.type == e.type && ep?.name == e.name)) Icon(Icons.Outlined.Check, "Выбрано") },
                            onClick = { routeMenu = false; CallState.endpoint(e) })
                        else {
                            DropdownMenuItem(text = { Text("Телефон") }, leadingIcon = { Icon(Icons.Outlined.PhoneInTalk, null) },
                                onClick = { routeMenu = false; CallState.route(CallAudioState.ROUTE_WIRED_OR_EARPIECE) })
                            DropdownMenuItem(text = { Text("Динамик") }, leadingIcon = { Icon(Icons.Outlined.VolumeUp, null) },
                                onClick = { routeMenu = false; CallState.route(CallAudioState.ROUTE_SPEAKER) })
                            DropdownMenuItem(text = { Text(audio.btName ?: "Bluetooth") }, leadingIcon = { Icon(Icons.Outlined.Bluetooth, null) },
                                onClick = { routeMenu = false; CallState.route(CallAudioState.ROUTE_BLUETOOTH) })
                        }
                    }
                } }
            }
            Spacer(Modifier.height(if (compact) 10.dp else 20.dp))
            Row(Modifier.fillMaxWidth()) {
                // Второй звонок на удержании — важнее «Переключить»; само удержание тогда в «Ещё».
                Cell {
                    if (held != null) Toggle(Icons.Outlined.SwapCalls, "Переключить", false) { held.doHold(false) }
                    else Toggle(if (c.state == Call.STATE_HOLDING) Icons.Outlined.PlayArrow else Icons.Outlined.Pause, if (c.state == Call.STATE_HOLDING) "Вернуть" else "Удержание",
                        c.state == Call.STATE_HOLDING, enabled = c.canHold && canTalk) { c.doHold(c.state != Call.STATE_HOLDING) }
                }
                Cell { Toggle(Icons.Outlined.EditNote, "Заметка", note.isNotBlank()) { unlocked { noteEdit = true } } }
                Cell { Box {
                    Toggle(Icons.Outlined.MoreHoriz, "Ещё", more) { more = true }
                    DropdownMenu(more, { more = false }) {
                        @Composable fun Item(text: String, icon: ImageVector, danger: Boolean = false, onClick: () -> Unit) = DropdownMenuItem(
                            text = { Text(text, color = if (danger) cs.error else Color.Unspecified) },
                            leadingIcon = { Icon(icon, null, tint = if (danger) cs.error else LocalContentColor.current) },
                            onClick = { more = false; onClick() })
                        if (canTalk && others.isEmpty()) Item("Добавить звонок", Icons.Outlined.AddIcCall) {
                            runCatching { ctx.startActivity(Intent(ctx, app.phoneapps.calls.MainActivity::class.java).setAction(Intent.ACTION_DIAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        }
                        if (c.canMerge) Item("Объединить в конференцию", Icons.AutoMirrored.Outlined.CallMerge) {
                            c.call?.let { k -> k.conferenceableCalls.firstOrNull()?.let { o -> k.conference(o) } ?: k.mergeConference() }
                        }
                        if (held != null && c.canHold) Item(if (c.state == Call.STATE_HOLDING) "Вернуть" else "Удержание", Icons.Outlined.Pause) { c.doHold(c.state != Call.STATE_HOLDING) }
                        if (!c.info.withheld) Item("Написать SMS", Icons.Outlined.Sms) {
                            if (c.call != null) runCatching { ctx.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + c.info.raw)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        }
                        Item(if (facts) "Скрыть подробности" else "Подробнее о номере", Icons.Outlined.Info) { facts = !facts }
                        if (unknown) {
                            Item("Сохранить в контакты", Icons.Outlined.PersonAdd) { addContact(ctx, c, false) }
                            Item("Сохранить как скрытый", Icons.Outlined.Lock) { addContact(ctx, c, true) }
                        }
                        Item("Качество звонка", Icons.Outlined.GraphicEq) { quality = true }
                        if (canFlag) Item("Это мошенник", Icons.Outlined.GppBad, danger = true) { fraudAsk = true }
                    }
                } }
            }
            }
            val hangup: @Composable () -> Unit = {
            FilledIconButton(onClick = { c.doHangup() }, enabled = !c.ending, modifier = Modifier.size(if (compact) 88.dp else 80.dp).semantics { contentDescription = "Завершить" }, shape = CircleShape,
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = END_RED, contentColor = Color.White, disabledContainerColor = END_RED.copy(alpha = 0.5f), disabledContentColor = Color.White)) {
                Icon(Icons.Filled.CallEnd, null, Modifier.size(36.dp))
            }
            }
            // «Спрашивать каждый раз»: Android ждёт, пока звонилка назовёт линию. Без ответа звонок не начнётся.
            val choosing = c.state == Call.STATE_SELECT_PHONE_ACCOUNT && c.call != null
            if (choosing) { SimChooser(c.call!!); Spacer(Modifier.height(if (compact) 12.dp else 24.dp)) }
            if (compact && !choosing) {
                // Мало места: «Завершить» — главная и выше всех, остальные кнопки открываются по «Кнопки».
                var showControls by remember(c.call) { mutableStateOf(false) }
                hangup()
                TextButton(onClick = { showControls = !showControls }) {
                    Icon(if (showControls) Icons.Outlined.ExpandMore else Icons.Outlined.ExpandLess, null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp))
                    Text(if (showControls) "Скрыть кнопки" else "Кнопки")
                }
                AnimatedVisibility(showControls || keypad) { Column { controls() } }
            } else if (choosing) {
                hangup()
            } else {
                controls()
                Spacer(Modifier.height(28.dp))
                hangup()
            }
        }
        }
        }
        }
        Spacer(Modifier.height(12.dp))
    }
    }
    // В примере экрана (c.call == null) заметка не сохраняется: номер там вымышленный или общий (900).
    if (noteEdit) NoteDialog(note, onDismiss = { noteEdit = false }) { t -> if (c.call != null) CallNotes.set(ctx, noteKey, t); note = t.trim(); noteEdit = false }
    if (quality) QualityDialog(c) { quality = false }
    if (fraudAsk) AlertDialog(onDismissRequest = { fraudAsk = false },
        icon = { Icon(Icons.Outlined.GppBad, null) },
        title = { Text("Это мошенник?") },
        text = { Text("Звонок завершится, а номер попадёт в «Тихие»: дальше он будет звонить без звука. Вернуть можно на вкладке «Тихие».") },
        confirmButton = { TextButton(onClick = {
            fraudAsk = false
            unlocked {
                if (c.call != null) { val k = Numbers.key(c.info.raw); val raw = c.info.raw; Graph.scope.launch { runCatching { Graph.store.hide(k, raw) } } }
                c.doHangup()
            }
        }) { Text("Завершить и заглушить", color = cs.error) } },
        dismissButton = { TextButton(onClick = { fraudAsk = false }) { Text("Отмена") } })
}

/** «Записать» под временем разговора; во время записи — её время, касание останавливает. */
@Composable
private fun RecordChip(c: UiCall, now: Long) {
    val s by Graph.settingsState.collectAsStateWithLifecycle()
    val st by CallRecorder.state.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme
    val phase = if (st.call == c.call) st.phase else RecPhase.IDLE
    if (!CallRecorder.supported || (s.recordMode == app.phoneapps.calls.data.REC_OFF && phase == RecPhase.IDLE)) return
    val on = phase == RecPhase.RECORDING
    Spacer(Modifier.height(6.dp))
    FilterChip(on, enabled = phase != RecPhase.STARTING, onClick = { if (on) CallRecorder.stopByUser() else CallRecorder.start(c) },
        label = { Text(when (phase) { RecPhase.RECORDING -> "Запись " + fmt(now - st.since); RecPhase.STARTING -> "Включаю запись…"; RecPhase.IDLE -> "Записать" }) },
        leadingIcon = { Icon(if (on) Icons.Outlined.StopCircle else Icons.Outlined.FiberManualRecord, if (on) "Остановить запись" else null, Modifier.size(18.dp), tint = if (on) cs.onErrorContainer else END_RED) },
        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = cs.errorContainer, selectedLabelColor = cs.onErrorContainer))
    // Честно о плохой записи — пока её ещё можно исправить.
    val warn = when {
        st.call != c.call -> null
        st.error != null -> "Запись не идёт: " + st.error
        on && st.source == RecordFormat.SRC_MIC -> "Пишется только микрофон: включите динамик, чтобы слышать собеседника"
        on && !st.heard && now - st.since > 8_000 -> "В записи пока тишина"
        else -> null
    }
    if (warn != null) Text(warn, style = MaterialTheme.typography.labelMedium, color = cs.error, textAlign = TextAlign.Center)
}

private tailrec fun android.content.Context.findActivity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun addContact(ctx: android.content.Context, c: UiCall, hidden: Boolean) {
    if (c.call == null) return
    runCatching { ctx.startActivity(app.phoneapps.calls.MainActivity.addContactIntent(ctx, c.info.raw, hidden).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** Как сеть передаёт голос. Кодек выбирают модем и оператор; приложение его только показывает. */
private fun qualityText(c: UiCall): String? = when {
    c.wifi -> "Звонок по Wi‑Fi" + if (c.hd) " · HD-голос" else ""
    c.tech == 5 -> "VoLTE" + if (c.hd) " · HD-голос" else ""
    c.hd -> "HD-голос"
    c.tech == 1 -> "Сеть 2G/3G · обычное качество"
    else -> null
}

@Composable
private fun NoteDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var t by remember { mutableStateOf(initial) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text("Заметка к номеру") },
        text = { Column {
            Text("Видна только вам и хранится в телефоне. Покажется при следующем звонке с этого номера.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(t, { t = it }, Modifier.fillMaxWidth(), minLines = 3, placeholder = { Text("О чём договорились, что спросить…") })
        } },
        confirmButton = { TextButton(onClick = { onSave(t) }) { Text("Сохранить") } },
        dismissButton = { Row {
            if (initial.isNotBlank()) TextButton(onClick = { onSave("") }) { Text("Удалить") }
            TextButton(onClick = onDismiss) { Text("Отмена") }
        } })
}

@Composable
private fun QualityDialog(c: UiCall, onDismiss: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    fun open(action: String) { runCatching { ctx.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    AlertDialog(onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.GraphicEq, null) },
        title = { Text("Качество звонка") },
        text = { Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
            Text("Сейчас: " + (qualityText(c) ?: "сеть не сообщила"), style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            Text("Голос сжимают телефон и сеть оператора; приложение не может сделать кодек лучше само. Что помогает на деле:", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(6.dp))
            for (line in listOf(
                "VoLTE и звонки по Wi‑Fi дают HD-голос. Их включают в настройках SIM, если оператор их поддерживает.",
                "Без VoLTE на время звонка телефон уходит в 2G/3G: звук хуже, вызов дольше соединяется.",
                "На Pixel есть «Чистый звук при звонках» (Clear Calling): убирает шум вокруг собеседника. Ищите его в настройках звука.",
                "Гарнитура или наушники обычно слышно лучше, чем громкая связь.",
            )) Text("• " + line, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 2.dp))
        } },
        confirmButton = { TextButton(onClick = { onDismiss(); open(android.provider.Settings.ACTION_NETWORK_OPERATOR_SETTINGS) }) { Text("Настройки SIM") } },
        dismissButton = { TextButton(onClick = { onDismiss(); open(android.provider.Settings.ACTION_SOUND_SETTINGS) }) { Text("Настройки звука") } })
}

@Composable
private fun RowScope.Cell(content: @Composable () -> Unit) = Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) { content() }

private val END_RED = Color(0xFFD93025)

/**
 * Фон экрана звонка: мягкие пятна света, которые медленно плывут («северное сияние»).
 * Цвет — от звонящего: размытое фото контакта и его главный цвет, цвет логотипа банка,
 * своё оформление номера; подделка под банк — красный. Пока звонит или идёт вызов, движение быстрее.
 * Снизу фон плавно темнеет к цвету темы, чтобы кнопки и текст всегда читались.
 */
@Composable
private fun CallBackdrop(c: UiCall, look: app.phoneapps.calls.ui.Look?, waiting: Boolean) {
    val cs = MaterialTheme.colorScheme
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val fake = c.info.lookalikeOf != null
    val lookImg = look?.image
    val photo: androidx.compose.ui.graphics.ImageBitmap? = when {
        c.info.withheld || fake -> null
        lookImg != null -> remember(lookImg) { app.phoneapps.calls.ui.Looks.image(lookImg) }
        else -> app.phoneapps.calls.ui.rememberContactPhoto(c.info)
    }
    val logoPath = if (photo == null && !fake && c.info.contactName == null) c.info.bank?.logo else null
    val logo = logoPath?.let { p -> remember(p) { app.phoneapps.calls.ui.BankLogos.load(ctx, p) } }
    val brand = remember(photo, logo) { (photo ?: logo)?.let { dominantColor(it) } }
    val base = cs.surfaceContainerLowest
    val dark = base.luminance() < 0.5f
    // Без фото и своего цвета — свой оттенок у каждого номера (одинаковый при каждом звонке):
    // цвета темы бывают почти серыми (динамические цвета от обоев), поэтому оттенок берём из номера.
    val h = (c.info.raw.hashCode() and 0x7fffffff)
    fun hue(deg: Float) = Color(android.graphics.Color.HSVToColor(floatArrayOf(((deg % 360f) + 360f) % 360f, if (dark) 0.6f else 0.45f, 0.9f)))
    val own = look?.color?.let { Color(it) } ?: brand
    val baseHue = own?.let { val a = FloatArray(3); android.graphics.Color.colorToHSV(it.toArgb(), a); a[0] } ?: (h % 360).toFloat()
    val c1 = animatedAccent(when { fake -> cs.error; own != null -> own; else -> hue(baseHue) })
    val c2 = animatedAccent(if (fake) cs.errorContainer else hue(baseHue + 40f))
    val c3 = animatedAccent(if (fake) cs.error else hue(baseHue - 50f))
    val t = rememberInfiniteTransition(label = "bg")
    val ph by t.animateFloat(0f, 6.2831855f, infiniteRepeatable(tween(if (waiting) 9_000 else 20_000, easing = LinearEasing)), label = "ph")
    Box(Modifier.fillMaxSize()) {
        // Фото звонящего на весь экран, сильно размытое (размытие есть с Android 12).
        if (photo != null && android.os.Build.VERSION.SDK_INT >= 31) androidx.compose.foundation.Image(photo, null,
            Modifier.fillMaxSize().graphicsLayer { scaleX = 1.25f; scaleY = 1.25f; alpha = if (dark) 0.5f else 0.4f }.blur(72.dp, androidx.compose.ui.draw.BlurredEdgeTreatment.Rectangle),
            contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        val a = (if (dark) 0.5f else 0.38f) * (if (photo != null) 0.7f else 1f)
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val hh = size.height; val r = maxOf(w, hh)
            val breathe = if (waiting) 1f + 0.06f * kotlin.math.sin(ph * 3) else 1f
            fun blob(col: Color, x: Float, y: Float, rad: Float, al: Float) {
                val o = androidx.compose.ui.geometry.Offset(x, y)
                drawCircle(Brush.radialGradient(listOf(col.copy(alpha = al), col.copy(alpha = al * 0.35f), col.copy(alpha = 0f)), o, rad), rad, o)
            }
            blob(c1, w * (0.35f + 0.18f * kotlin.math.cos(ph)), hh * (0.2f + 0.06f * kotlin.math.sin(ph)), r * 0.7f * breathe, a)
            blob(c2, w * (0.9f + 0.12f * kotlin.math.sin(ph + 1.3f)), hh * (0.5f + 0.08f * kotlin.math.cos(ph + 0.7f)), r * 0.55f, a * 0.75f)
            blob(c3, w * (0.1f + 0.12f * kotlin.math.cos(ph + 2.4f)), hh * (0.78f + 0.05f * kotlin.math.sin(ph + 1.9f)), r * 0.5f * breathe, a * 0.6f)
        }
        // Снизу к цвету темы: кнопки и подписи на спокойном фоне.
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to base.copy(alpha = 0.15f), 0.4f to Color.Transparent, 0.62f to base.copy(alpha = 0.35f), 1f to base.copy(alpha = 0.9f))))
    }
}

/** Главный цвет картинки: самый «весомый» оттенок среди ярких точек (белый, чёрный и серый не в счёт). */
private fun dominantColor(img: androidx.compose.ui.graphics.ImageBitmap): Color? = runCatching {
    var b = img.asAndroidBitmap()
    if (b.config == android.graphics.Bitmap.Config.HARDWARE) b = b.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
    val n = 28; val bins = 12
    val w = DoubleArray(bins); val rs = DoubleArray(bins); val gs = DoubleArray(bins); val bs = DoubleArray(bins)
    val hsv = FloatArray(3)
    for (i in 0 until n) for (j in 0 until n) {
        val px = b.getPixel(i * (b.width - 1) / (n - 1), j * (b.height - 1) / (n - 1))
        if (android.graphics.Color.alpha(px) < 128) continue
        android.graphics.Color.colorToHSV(px, hsv)
        if (hsv[1] < 0.25f || hsv[2] < 0.25f) continue
        val k = ((hsv[0] / 360f) * bins).toInt().coerceIn(0, bins - 1)
        val wt = (hsv[1] * hsv[2]).toDouble()
        w[k] += wt; rs[k] += android.graphics.Color.red(px) * wt; gs[k] += android.graphics.Color.green(px) * wt; bs[k] += android.graphics.Color.blue(px) * wt
    }
    val k = w.indices.maxByOrNull { w[it] } ?: return@runCatching null
    if (w[k] < 3.0) return@runCatching null
    val px = android.graphics.Color.rgb((rs[k] / w[k]).toInt(), (gs[k] / w[k]).toInt(), (bs[k] / w[k]).toInt())
    android.graphics.Color.colorToHSV(px, hsv)
    hsv[1] = hsv[1].coerceAtLeast(0.55f); hsv[2] = hsv[2].coerceAtLeast(0.8f)
    Color(android.graphics.Color.HSVToColor(hsv))
}.getOrNull()

@Composable
private fun animatedAccent(c: Color): Color = androidx.compose.animation.animateColorAsState(c, tween(600), label = "accent").value

private fun UiCall.doAnswer() { call?.answer(VideoProfile.STATE_AUDIO_ONLY) ?: Demo.answer() }

/** Выбор SIM для начатого звонка: все линии, которые предлагает система, сколько бы их ни было. */
@Composable
private fun SimChooser(call: Call) {
    val sims by app.phoneapps.calls.sim.Sims.state.collectAsStateWithLifecycle()
    val list = remember(call, sims) { app.phoneapps.calls.sim.Sims.choices(call) }
    var always by remember(call) { mutableStateOf(false) }
    var sent by remember(call) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (list.isEmpty()) "Нет SIM, с которой можно позвонить" else "С какой SIM позвонить?", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (s in list) FilledTonalButton(enabled = !sent, onClick = { sent = true; call.phoneAccountSelected(s.handle, always) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Text(s.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
        }
        if (list.isNotEmpty()) Row(Modifier.clip(RoundedCornerShape(12.dp)).clickable(enabled = !sent) { always = !always }.padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(always, onCheckedChange = { always = it }, enabled = !sent)
            Text("Всегда звонить с этой SIM", style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private fun UiCall.doReject() { call?.reject(false, null) ?: Demo.end() }
private fun UiCall.doHangup() { call?.let { CallState.hangup(it) } ?: Demo.end() }
private fun UiCall.doHold(on: Boolean) { call?.let { if (on) it.hold() else it.unhold() } ?: Demo.hold(on) }
private val ANSWER_GREEN = Color(0xFF1E8E3E)

/** Аватар; пока идёт вызов или звонит входящий — от него расходятся мягкие кольца. */
@Composable
private fun PulsingAvatar(c: UiCall, pulse: Boolean) {
    val ring = if (c.info.lookalikeOf != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val t = rememberInfiniteTransition(label = "pulse")
    val p by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart), label = "p")
    Box(Modifier.size(176.dp), contentAlignment = Alignment.Center) {
        if (pulse) for (k in 0..1) {
            val f = (p + k * 0.5f) % 1f
            Box(Modifier.size(120.dp).graphicsLayer { scaleX = 1f + f * 0.45f; scaleY = 1f + f * 0.45f; alpha = (1f - f) * 0.35f }
                .clip(CircleShape).background(ring))
        }
        val enter = remember { androidx.compose.animation.core.Animatable(0.6f) }
        LaunchedEffect(Unit) { enter.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.55f, stiffness = 300f)) }
        Box(Modifier.graphicsLayer { scaleX = enter.value; scaleY = enter.value; alpha = ((enter.value - 0.6f) / 0.4f).coerceIn(0f, 1f) }) { Avatar(c.info, 120.dp) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrustChips(c: UiCall, locked: Boolean) {
    val cs = MaterialTheme.colorScheme
    val chips = buildList {
        // На заблокированном экране скрытый контакт выглядит как обычный: значок выдал бы, что он скрытый.
        if (c.info.contactName != null) add(if (c.info.hidden && !locked) Triple(Icons.Outlined.Lock, "Скрытый контакт", cs.secondaryContainer)
            else Triple(Icons.Outlined.Person, "Контакт", cs.secondaryContainer))
        if (c.info.lookalikeOf != null) add(Triple(Icons.Outlined.GppBad, "Похож на банк", cs.errorContainer))
        else if (c.info.bank != null) add(Triple(Icons.Outlined.AccountBalance, "Номер из справочника банка", cs.secondaryContainer))
        if (c.info.withheld) add(Triple(Icons.Outlined.VisibilityOff, "Номер скрыт", cs.surfaceContainerHigh))
        if (c.info.contactName == null && c.info.bank == null) when (c.info.verdict?.level) {
            app.phoneapps.calls.smart.Level.SPAM -> add(Triple(Icons.Outlined.GppBad, "Спам по базе", cs.errorContainer))
            app.phoneapps.calls.smart.Level.SUSPICIOUS -> add(Triple(Icons.Outlined.GppBad, "Есть жалобы", cs.tertiaryContainer))
            else -> {}
        }
        if (c.info.contactName == null && c.info.dbName != null) add(Triple(Icons.Outlined.AccountBalance,
            "Справочник: " + (app.phoneapps.calls.smart.CallerInfo.SHORT[c.info.dbName!!.source] ?: ""), cs.surfaceContainerHigh))
        if (c.silent) add(Triple(Icons.Outlined.NotificationsOff, "Без звука" + (c.silentReason?.let { ": $it" } ?: ""), cs.surfaceContainerHigh))
    }
    if (chips.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((icon, text, bg) in chips) Surface(color = bg, shape = RoundedCornerShape(50)) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text(text, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun Warning(bg: Color, fg: Color, text: String) {
    Spacer(Modifier.height(8.dp))
    Surface(color = bg, contentColor = fg, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.GppBad, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Второй звонок (ожидание или удержание) — карточка сверху. */
@Composable
private fun OtherCalls(others: List<UiCall>) {
    for (o in others) Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(o.info, 36.dp); Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(o.info.title, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                Text(listOfNotNull(stateText(o) ?: "Разговор", o.info.nameNote).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (o.state == Call.STATE_HOLDING) TextButton(onClick = { o.doHold(false) }) { Text("Переключить") }
            IconButton(onClick = { o.doHangup() }) { Icon(Icons.Filled.CallEnd, "Завершить", tint = END_RED) }
        }
    }
}

private fun endReason(code: Int) = when (code) {
    android.telecom.DisconnectCause.BUSY -> " · занято"
    android.telecom.DisconnectCause.REJECTED -> " · отклонён"
    android.telecom.DisconnectCause.MISSED -> " · пропущен"
    android.telecom.DisconnectCause.REMOTE -> " · собеседник положил трубку"
    android.telecom.DisconnectCause.ERROR -> " · ошибка сети"
    else -> ""
}

private fun fmt(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); return "%d:%02d".format(s / 60, s % 60) }

@Composable
private fun RoundAction(icon: ImageVector, label: String, bg: Color, fg: Color, pulse: Boolean = false, size: androidx.compose.ui.unit.Dp = 80.dp,
                        onPress: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val s = if (pulse) rememberInfiniteTransition(label = "a").animateFloat(1f, 1.08f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "s").value else 1f
    // Касание в первые 400 мс после показа экрана не считается (случайное нажатие при включении экрана).
    val shownAt = remember { android.os.SystemClock.uptimeMillis() }
    val once = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val fire = { if (android.os.SystemClock.uptimeMillis() - shownAt > 400 && (!onPress || once.compareAndSet(false, true))) onClick() }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        val m = Modifier.size(size).graphicsLayer { scaleX = s; scaleY = s }.let {
            if (onPress) it.pointerInput(Unit) { awaitEachGesture { awaitFirstDown(); fire() } } else it
        }
        FilledIconButton(onClick = { fire() }, modifier = m.semantics { contentDescription = label }, shape = CircleShape,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = bg, contentColor = fg)) { Icon(icon, null, Modifier.size(size * 0.42f)) }
        Spacer(Modifier.height(8.dp)); Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun Toggle(icon: ImageVector, label: String, on: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(max = 128.dp)) {
        FilledTonalIconToggleButton(checked = on, onCheckedChange = { onClick() }, enabled = enabled, modifier = Modifier.size(width = 76.dp, height = 60.dp), shape = RoundedCornerShape(22.dp)) { Icon(icon, label, Modifier.size(28.dp)) }
        Spacer(Modifier.height(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            color = if (enabled) Color.Unspecified else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f))
    }
}
