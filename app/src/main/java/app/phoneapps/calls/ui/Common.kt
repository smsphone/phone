package app.phoneapps.calls.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.GppBad
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.phoneapps.calls.smart.CallerInfo

@Composable
fun Avatar(info: CallerInfo, size: Dp = 48.dp) {
    val cs = MaterialTheme.colorScheme
    val look = if (info.withheld || info.lookalikeOf != null) null else rememberLook(app.phoneapps.calls.smart.Numbers.key(info.raw))
    val letter0 = info.contactName?.firstOrNull { it.isLetter() }
    // 1) своё оформление с фото, эмодзи или значком — главнее всего.
    if (look != null && (look.image != null || look.emoji != null || look.icon != null)) {
        LookAvatar(look, size, letter0, cs.primaryContainer, cs.onPrimaryContainer)
        return
    }
    // 2) фото из контакта телефона, 3) собранное из мессенджера или добавленное вручную.
    val photo = rememberContactPhoto(info)
    if (photo != null) { PhotoAvatar(photo, size); return }
    // Своё оформление только с цветом — буква в этом цвете.
    if (look != null) {
        LookAvatar(look, size, letter0, cs.primaryContainer, cs.onPrimaryContainer)
        return
    }
    if (info.lookalikeOf == null && info.contactName == null && BankLogo(info.bank?.logo, size)) return
    val pal = listOf(cs.primaryContainer to cs.onPrimaryContainer, cs.secondaryContainer to cs.onSecondaryContainer, cs.tertiaryContainer to cs.onTertiaryContainer)
    val (bg, fg) = if (info.lookalikeOf != null) cs.errorContainer to cs.onErrorContainer else pal[(info.raw.hashCode() and 0x7fffffff) % pal.size]
    Box(Modifier.size(size).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
        val letter = info.contactName?.firstOrNull { it.isLetter() }?.uppercaseChar()
        when {
            info.lookalikeOf != null -> Icon(Icons.Outlined.GppBad, null, tint = fg, modifier = Modifier.size(size * 0.5f))
            info.bank != null && info.contactName == null -> Icon(Icons.Outlined.AccountBalance, null, tint = fg, modifier = Modifier.size(size * 0.5f))
            letter != null -> Text(letter.toString(), color = fg, fontSize = (size.value * 0.4f).sp, fontWeight = FontWeight.Medium)
            else -> Icon(Icons.Outlined.Person, null, tint = fg, modifier = Modifier.size(size * 0.55f))
        }
    }
}

/** Сегмент сгруппированного списка (Material 3 Expressive): у первого скруглён верх, у последнего — низ. */
fun segmentShape(i: Int, n: Int): androidx.compose.ui.graphics.Shape {
    val big = 22.dp; val small = 6.dp
    val top = if (i == 0) big else small; val bottom = if (i == n - 1) big else small
    return androidx.compose.foundation.shape.RoundedCornerShape(top, top, bottom, bottom)
}

@Composable
fun Modifier.segment(i: Int, n: Int): Modifier = this.padding(horizontal = 12.dp).padding(bottom = 2.dp)
    .clip(segmentShape(i, n)).background(MaterialTheme.colorScheme.surfaceContainer)

/** Заголовок группы над карточками. */
@Composable
fun GroupHeader(t: String) = Text(t, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(start = 28.dp, top = 18.dp, bottom = 8.dp))

@Composable
fun FactsList(facts: List<Pair<String, String>>) {
    androidx.compose.foundation.text.selection.SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for ((k, v) in facts) Row {
                Text("$k: ", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(v, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private val KEYS = listOf("1" to "", "2" to "АБВГ", "3" to "ДЕЖЗ", "4" to "ИЙКЛ", "5" to "МНОП", "6" to "РСТУ", "7" to "ФХЦЧ", "8" to "ШЩЪЫ", "9" to "ЬЭЮЯ", "*" to "", "0" to "+", "#" to "")

@Composable
fun Dialpad(modifier: Modifier = Modifier, onLong0: (() -> Unit)? = null, onKey: (Char) -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (row in KEYS.chunked(3)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            for ((d, sub) in row) Box(
                Modifier.size(76.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable { onKey(d[0]) },
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(d, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                    if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
