package app.phoneapps.calls.ui.home

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import app.phoneapps.calls.BuildConfig
import app.phoneapps.calls.data.LinkKind
import app.phoneapps.calls.data.Messenger
import app.phoneapps.calls.data.MessengerLink
import app.phoneapps.calls.data.Messengers
import app.phoneapps.calls.data.TAP_CALL
import app.phoneapps.calls.data.TAP_DETAILS
import app.phoneapps.calls.data.TAP_SMS
import app.phoneapps.calls.data.TAP_TELEGRAM
import app.phoneapps.calls.data.TAP_WHATSAPP
import app.phoneapps.calls.demo.DemoMode
import app.phoneapps.calls.smart.CallerInfo
import app.phoneapps.calls.ui.requestCall

/*
 * Нажатие, кнопка справа и меню по долгому нажатию — общие для «Недавних», «Контактов» и «Тихих»:
 * настройка «Нажатие на строку» (AppSettings.contactTap) действует на всех трёх вкладках одинаково.
 */

/**
 * Что сделает касание строки: выбранное в настройках [mode] или сведения, если действие невозможно или рискованно.
 * [risky] — спам, жалобы, похож на банк, «сбросили сразу» с незнакомого: случайное касание им не перезванивает.
 */
internal fun rowTap(mode: Int, withheld: Boolean, risky: Boolean, hasChat: Boolean): Int = when {
    withheld || risky -> TAP_DETAILS
    mode == TAP_WHATSAPP || mode == TAP_TELEGRAM -> if (hasChat) mode else TAP_DETAILS
    mode == TAP_CALL || mode == TAP_SMS -> mode
    else -> TAP_DETAILS
}

/** Чат контакта в мессенджере, выбранном для нажатия. */
internal fun tapChat(mode: Int, links: List<MessengerLink>): MessengerLink? {
    val want = when (mode) {
        TAP_WHATSAPP -> setOf(Messenger.WHATSAPP, Messenger.WA_BUSINESS)
        TAP_TELEGRAM -> setOf(Messenger.TELEGRAM)
        else -> return null
    }
    return links.firstOrNull { it.messenger in want && it.kind == LinkKind.CHAT }
}

internal fun runTap(ctx: Context, tap: Int, number: String, chat: MessengerLink?, onDetails: () -> Unit) {
    when (tap) {
        TAP_CALL -> requestCall(ctx, number)
        TAP_SMS -> writeSms(ctx, number)
        TAP_WHATSAPP, TAP_TELEGRAM -> if (chat != null) Messengers.open(ctx, chat) else onDetails()
        else -> onDetails()
    }
}

internal fun writeSms(ctx: Context, number: String) {
    if (BuildConfig.DEMO) { DemoMode.toast(ctx); return }
    runCatching { ctx.startActivity(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null))) }
}

/** Кнопка справа дополняет касание: касание звонит — здесь сведения, иначе — трубка. */
@Composable
internal fun RowButton(tap: Int, number: String, withheld: Boolean, onDetails: () -> Unit) {
    val ctx = LocalContext.current
    if (tap == TAP_CALL) IconButton(onClick = onDetails) { Icon(Icons.Outlined.Info, "Сведения") }
    else FilledTonalIconButton(onClick = { requestCall(ctx, number) }, enabled = !withheld) { Icon(Icons.Filled.Call, "Позвонить") }
}

/** Меню по долгому нажатию. onDelete = null — удалять нечего (вкладка «Контакты»). */
@Composable
internal fun RowMenu(open: Boolean, onDismiss: () -> Unit, info: CallerInfo, onDetails: () -> Unit, onEdit: (Long) -> Unit,
                     deleteText: String = "Удалить", onDelete: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    @Composable fun Item(text: String, icon: ImageVector, danger: Boolean = false, act: () -> Unit) {
        val c = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
        DropdownMenuItem(text = { Text(text, color = c) }, leadingIcon = { Icon(icon, null, tint = c) }, onClick = { onDismiss(); act() })
    }
    DropdownMenu(open, onDismiss, Modifier.widthIn(min = 220.dp), offset = DpOffset(72.dp, 0.dp)) {
        Item("Подробнее", Icons.Outlined.Info, act = onDetails)
        if (!info.withheld) {
            Item("Позвонить", Icons.Filled.Call) { requestCall(ctx, info.raw) }
            Item("Написать SMS", Icons.Outlined.Sms) { writeSms(ctx, info.raw) }
        }
        info.contactId?.let { id -> Item("Изменить контакт", Icons.Outlined.Edit) { onEdit(id) } }
        if (onDelete != null) { HorizontalDivider(); Item(deleteText, Icons.Outlined.Delete, danger = true, act = onDelete) }
    }
}
