package app.phoneapps.calls.volte

import android.content.ComponentName
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import kotlin.system.exitProcess

/**
 * Служба Shizuku (UserService). Shizuku запускает её в своём процессе с uid shell, поэтому вызовы отсюда
 * идут от имени shell. Скрытые API — только отражением: в процессе app_process ограничений на них нет,
 * а заглушки скрытого SDK проекту не нужны.
 *
 * Основано на PrivilegedService и InstrumentationStarter из Pixel IMS 1.5.0
 * (https://github.com/kyujin-cho/pixel-volte-patch, GPL-3.0).
 *
 * Конструктор без параметров обязателен: Shizuku создаёт класс по имени (см. proguard-rules.pro).
 */
class VolteUserService : IVolteService.Stub() {

    override fun destroy() { exitProcess(0) }

    override fun startBroker(component: ComponentName, args: Bundle, userId: Int): String? = guard("startBroker") {
        val am = stub("android.app.IActivityManager", service("activity"))
        // Соединение создаётся здесь, в процессе shell: только такое AMS разрешает отдать брокеру права shell.
        val connection = Class.forName("android.app.UiAutomationConnection").getDeclaredConstructor().newInstance()
        val method = am.javaClass.methods.firstOrNull { it.name == "startInstrumentation" }
            ?: error("нет IActivityManager.startInstrumentation")
        // Подпись (ComponentName, String profile, int flags, Bundle, IInstrumentationWatcher, IUiAutomationConnection, int userId, String abi)
        // стабильна с Android 12, но это скрытый API: параметры раскладываются по типам. Первый int — флаги, второй — пользователь.
        var ints = 0
        val params = method.parameterTypes.map { t ->
            when {
                t == ComponentName::class.java -> component
                t == Bundle::class.java -> args
                t == Int::class.javaPrimitiveType -> if (ints++ == 0) INSTR_FLAG_NO_RESTART else userId
                t == Boolean::class.javaPrimitiveType -> false
                t == Long::class.javaPrimitiveType -> 0L
                t.name == "android.app.IUiAutomationConnection" -> connection
                else -> null // профиль, ABI, наблюдатель (итог брокер сообщает внутри своего процесса)
            }
        }.toTypedArray()
        val started = call(method, am, *params) as? Boolean ?: true
        if (started) null else "startInstrumentation вернул false"
    }

    override fun imsRegistered(subId: Int): Int = try {
        val tel = telephony()
        val answer = listOf("isImsRegisteredForSubscriber", "isImsRegistered").firstNotNullOfOrNull { name ->
            runCatching {
                val m = tel.javaClass.methods.firstOrNull { it.name == name && it.parameterTypes.contentEquals(arrayOf(Int::class.javaPrimitiveType)) }
                m?.let { call(it, tel, subId) as? Boolean }
            }.onFailure { Log.w(TAG, "$name($subId): $it") }.getOrNull()
        }
        when (answer) { true -> 1; false -> 0; null -> -1 }
    } catch (e: Throwable) { Log.w(TAG, "imsRegistered: $e"); -1 }

    override fun resetIms(slotIndex: Int): String? = guard("resetIms") {
        val tel = telephony()
        val reset = tel.javaClass.methods.firstOrNull { it.name == "resetIms" && it.parameterTypes.size == 1 }
        if (reset != null) call(reset, tel, slotIndex)
        else {
            // Старые сборки: выключить и включить IMS.
            call(tel.javaClass.getMethod("disableIms", Int::class.javaPrimitiveType), tel, slotIndex)
            call(tel.javaClass.getMethod("enableIms", Int::class.javaPrimitiveType), tel, slotIndex)
        }
        null
    }

    override fun setVoimsOptIn(subId: Int, value: Int): String? = guard("setVoimsOptIn") {
        val tel = telephony()
        val m = tel.javaClass.getMethod("setImsProvisioningInt", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
        val status = call(m, tel, subId, KEY_VOIMS_OPT_IN_STATUS, value) as? Int
        // ImsConfig: 0 — SUCCESS, 1 — FAILED.
        if (status == null || status == 0) null else "статус $status"
    }

    override fun setAdvancedCalling(subId: Int, enabled: Boolean): String? = guard("setAdvancedCalling") {
        val tel = telephony()
        val m = tel.javaClass.getMethod("setAdvancedCallingSettingEnabled", Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
        call(m, tel, subId, enabled)
        null
    }

    private fun telephony(): Any = stub("com.android.internal.telephony.ITelephony", service("phone"))

    private fun service(name: String): IBinder =
        Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, name) as? IBinder
            ?: error("нет системной службы $name")

    private fun stub(iface: String, binder: IBinder): Any =
        Class.forName("$iface\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            ?: error("нет $iface")

    /** Вызов с настоящей причиной ошибки вместо обёртки отражения. */
    private fun call(m: Method, target: Any, vararg args: Any?): Any? =
        try { m.invoke(target, *args) } catch (e: InvocationTargetException) { throw e.cause ?: e }

    /** Сбой скрытого API не должен ронять процесс службы: ошибка возвращается текстом. */
    private inline fun guard(what: String, block: () -> String?): String? = try { block() } catch (e: Throwable) {
        Log.w(TAG, "$what: $e")
        e.message?.takeIf { it.isNotBlank() }?.let { e.javaClass.simpleName + ": " + it } ?: e.javaClass.simpleName
    }

    private companion object {
        const val TAG = "VolteUserService"
        /** ActivityManager.INSTR_FLAG_NO_RESTART (API 31+): запустить брокер в уже работающем процессе приложения. */
        const val INSTR_FLAG_NO_RESTART = 8
        /** ProvisioningManager.KEY_VOIMS_OPT_IN_STATUS. */
        const val KEY_VOIMS_OPT_IN_STATUS = 68
    }
}
