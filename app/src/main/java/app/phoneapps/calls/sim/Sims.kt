package app.phoneapps.calls.sim

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telecom.Call
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import app.phoneapps.calls.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow

/** Линия, с которой можно позвонить: SIM, eSIM или другой аккаунт звонков (SIP). id — PhoneAccountHandle.id, он же в журнале. */
data class Sim(val handle: PhoneAccountHandle, val subId: Int, val slot: Int, val label: String) {
    val id: String get() = handle.id
}

/**
 * Все включённые SIM и eSIM, сколько бы их ни было. Выбор линии для звонка остаётся за системой
 * («SIM для звонков»); если там «спрашивать», звонок приходит в STATE_SELECT_PHONE_ACCOUNT и линию
 * выбирают на экране разговора (InCallActivity.SimChooser) — так работают все пути: журнал, уведомление, ПК.
 */
object Sims {
    val state = MutableStateFlow<List<Sim>>(emptyList())

    /** Больше одной линии: только тогда экраны показывают SIM. */
    val several: Boolean get() = state.value.size > 1

    fun allowed(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

    /** Перечитать список (binder-запросы: не в главном потоке). */
    fun refresh(ctx: Context) { state.value = if (BuildConfig.DEMO || !allowed(ctx)) emptyList() else runCatching { load(ctx) }.getOrDefault(emptyList()) }

    @SuppressLint("MissingPermission")
    private fun load(ctx: Context): List<Sim> {
        val telecom = ctx.getSystemService(TelecomManager::class.java)
        val subs = ctx.getSystemService(SubscriptionManager::class.java)?.activeSubscriptionInfoList.orEmpty()
        return telecom.callCapablePhoneAccounts.mapNotNull { h ->
            val acc = telecom.getPhoneAccount(h) ?: return@mapNotNull null
            val sim = acc.hasCapabilities(PhoneAccount.CAPABILITY_SIM_SUBSCRIPTION)
            val info = if (sim) subOf(ctx, h, subs) else null
            val name = acc.label?.toString().orEmpty()
            if (info != null) Sim(h, info.subscriptionId, info.simSlotIndex, SimLabel.of(info.simSlotIndex, info.isEmbedded, info.displayName?.toString().orEmpty().ifBlank { name }))
            else Sim(h, -1, Int.MAX_VALUE, name.ifBlank { if (sim) "SIM" else "Другая линия" })
        }.sortedBy { it.slot }
    }

    @SuppressLint("MissingPermission", "HardwareIds")
    private fun subOf(ctx: Context, h: PhoneAccountHandle, subs: List<SubscriptionInfo>): SubscriptionInfo? {
        if (Build.VERSION.SDK_INT >= 30) {
            val id = runCatching { ctx.getSystemService(TelephonyManager::class.java).getSubscriptionId(h) }.getOrDefault(-1)
            subs.firstOrNull { it.subscriptionId == id }?.let { return it }
        }
        // Android 10: id аккаунта — ICCID (может быть скрыт от приложений) или номер подписки.
        return subs.firstOrNull { (!it.iccId.isNullOrEmpty() && it.iccId == h.id) || it.subscriptionId.toString() == h.id }
    }

    fun byHandle(h: PhoneAccountHandle?): Sim? = h?.let { state.value.firstOrNull { s -> s.handle == it } }

    /** Подпись линии для экранов; null — SIM одна или эта линия неизвестна (карту вынули). */
    fun label(h: PhoneAccountHandle?): String? = if (several) byHandle(h)?.label else null
    fun labelById(id: String?): String? = if (several && !id.isNullOrEmpty()) state.value.firstOrNull { it.id == id }?.label else null

    /** SIM для звонков по умолчанию; null — «спрашивать каждый раз». */
    @SuppressLint("MissingPermission")
    fun default(ctx: Context): Sim? = if (!allowed(ctx)) null else runCatching { byHandle(ctx.getSystemService(TelecomManager::class.java).getDefaultOutgoingPhoneAccount("tel")) }.getOrNull()

    /** Из чего выбирать для звонка: список самой системы (она могла убрать неподходящие линии), иначе все. */
    @Suppress("DEPRECATION")
    fun choices(call: Call): List<Sim> {
        val all = state.value
        val d = call.details ?: return all
        val offered = (d.intentExtras?.getParcelableArrayList<PhoneAccountHandle>(Call.AVAILABLE_PHONE_ACCOUNTS)
            ?: d.extras?.getParcelableArrayList<PhoneAccountHandle>(Call.AVAILABLE_PHONE_ACCOUNTS)).orEmpty()
        if (offered.isEmpty()) return all
        return offered.map { h -> all.firstOrNull { it.handle == h } ?: Sim(h, -1, Int.MAX_VALUE, "Линия " + (offered.indexOf(h) + 1)) }.sortedBy { it.slot }
    }
}
