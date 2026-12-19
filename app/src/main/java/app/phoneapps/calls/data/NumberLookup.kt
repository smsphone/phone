package app.phoneapps.calls.data

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * «Кто это?» для незнакомого номера: открыть номер в приложении, которое уже стоит на телефоне
 * (Telegram и его форки, WhatsApp, определители номеров). Имя показывает само приложение — если
 * человек разрешил находить себя по номеру. Наше приложение в сеть не ходит; номер получает только
 * то приложение, которое выбрали.
 */
data class LookupTarget(val title: String, val pkg: String, val kind: Kind) {
    enum class Kind { TELEGRAM, WHATSAPP, SHARE }
}

object NumberLookup {
    private val share = listOf(
        "app.source.getcontact" to "GetContact", "com.numbuster.android" to "NumBuster",
        "com.truecaller" to "Truecaller", "com.kaspersky.who_calls" to "Kaspersky Who Calls",
    )

    /** Только установленные приложения, в порядке: Telegram, WhatsApp, определители. */
    fun targets(ctx: Context): List<LookupTarget> = buildList {
        Messengers.app(ctx, Messenger.TELEGRAM)?.let { add(LookupTarget(label(ctx, it) ?: "Telegram", it, LookupTarget.Kind.TELEGRAM)) }
        Messengers.app(ctx, Messenger.WHATSAPP)?.let { add(LookupTarget("WhatsApp", it, LookupTarget.Kind.WHATSAPP)) }
            ?: Messengers.app(ctx, Messenger.WA_BUSINESS)?.let { add(LookupTarget("WhatsApp Business", it, LookupTarget.Kind.WHATSAPP)) }
        for ((p, t) in share) if (has(ctx, p)) add(LookupTarget(t, p, LookupTarget.Kind.SHARE))
    }

    /** digits — номер в международном виде без «+», например 79990001234. */
    fun open(ctx: Context, t: LookupTarget, digits: String, tgUsername: String? = null): Boolean = runCatching {
        if (app.phoneapps.calls.BuildConfig.DEMO) { app.phoneapps.calls.demo.DemoMode.toast(ctx); return@runCatching true }
        val i = when (t.kind) {
            // Известен @username (нашли через вход в Telegram) — открываем по нему: так профиль открывается всегда.
            LookupTarget.Kind.TELEGRAM -> Intent(Intent.ACTION_VIEW, Uri.parse(if (tgUsername != null) "tg://resolve?domain=$tgUsername" else "tg://resolve?phone=$digits"))
            LookupTarget.Kind.WHATSAPP -> Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$digits"))
            LookupTarget.Kind.SHARE -> Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "+$digits")
        }
        ctx.startActivity(i.setPackage(t.pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }.getOrDefault(false)

    private fun has(ctx: Context, p: String) = runCatching { ctx.packageManager.getPackageInfo(p, 0); true }.getOrDefault(false)
    private fun label(ctx: Context, p: String) = runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(p, 0)).toString() }.getOrNull()
}
