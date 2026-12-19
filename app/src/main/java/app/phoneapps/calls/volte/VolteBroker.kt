package app.phoneapps.calls.volte

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Instrumentation
import android.app.UiAutomation
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.telephony.CarrierConfigManager
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

/**
 * Брокер: instrumentation самого приложения. Его запускает служба Shizuku из процесса shell
 * (INSTR_FLAG_NO_RESTART — внутри уже работающего процесса «Телефона», без перезапуска), с UiAutomationConnection,
 * которым владеет shell. Брокер принимает права shell через публичный UiAutomation.adoptShellPermissionIdentity()
 * и вызывает CarrierConfigManager.overrideConfig(subId, bundle, persistent = false).
 *
 * Зачем так: с патчей безопасности 2025-10 прямой вызов overrideConfig из shell отклоняется, а persistent = true
 * на Android 16 (патч 2025-12+) и 17 запрещён. Временная (до перезагрузки) замена — то, что работает; заново её ставит
 * VolteAuto после загрузки.
 *
 * Аргументы брокера — только номер запроса. Сами значения лежат в [requests] внутри процесса: брокер, запущенный
 * кем-то ещё (adb shell am instrument), с чужим номером ничего не делает.
 *
 * Основано на BrokerInstrumentation из Pixel IMS 1.5.0 (https://github.com/kyujin-cho/pixel-volte-patch, GPL-3.0).
 */
class VolteBroker : Instrumentation() {
    /** Что сделать: для каждой подписки — набор значений или null (сбросить замену). */
    class Request(val overrides: List<Pair<Int, PersistableBundle?>>, val clearFirst: Boolean) {
        /** null — получилось, иначе текст ошибки. */
        val done = CompletableDeferred<String?>()
    }

    private var id: String? = null

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        id = arguments?.getString(ARG_ID)
        // onCreate идёт в главном потоке приложения; работа — в потоке instrumentation (onStart).
        start()
    }

    override fun onStart() {
        super.onStart()
        val req = id?.let { requests.remove(it) }
        if (req == null) { finish(Activity.RESULT_CANCELED, Bundle()); return }
        val error = try {
            withShellIdentity {
                val ccm = targetContext.getSystemService(CarrierConfigManager::class.java) ?: error("нет CarrierConfigManager")
                for ((subId, values) in req.overrides) {
                    if (req.clearFirst && values != null) overrideConfig(ccm, subId, null)
                    overrideConfig(ccm, subId, values)
                }
            }
            null
        } catch (e: Throwable) {
            Log.e(TAG, "overrideConfig failed", e)
            e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
        }
        req.done.complete(error)
        finish(if (error == null) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle())
    }

    @SuppressLint("WrongConstant") // сочетание двух флагов UiAutomation
    private fun obtainUiAutomation(): UiAutomation? {
        // Службы специальных возможностей пользователя не трогаем; на Android 13+ доступ к ним вообще не нужен — только права.
        var flags = UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) flags = flags or UiAutomation.FLAG_DONT_USE_ACCESSIBILITY
        // Сразу после старта соединение бывает не готово: несколько попыток.
        repeat(UI_AUTOMATION_ATTEMPTS) { attempt ->
            try { getUiAutomation(flags)?.let { return it } } catch (e: RuntimeException) { Log.w(TAG, "getUiAutomation, попытка ${attempt + 1}: $e") }
            Thread.sleep(500)
        }
        return null
    }

    private fun withShellIdentity(block: () -> Unit) {
        val ua = obtainUiAutomation() ?: error("UiAutomation недоступен")
        ua.adoptShellPermissionIdentity()
        try { block() } finally { runCatching { ua.dropShellPermissionIdentity() } }
    }

    private fun overrideConfig(ccm: CarrierConfigManager, subId: Int, values: PersistableBundle?) {
        val three = method("overrideConfig", Int::class.javaPrimitiveType!!, PersistableBundle::class.java, Boolean::class.javaPrimitiveType!!)
        if (three != null) { invoke(three, ccm, subId, values, false); return }
        // Android 10: только вариант без persistent (он и так временный).
        val two = method("overrideConfig", Int::class.javaPrimitiveType!!, PersistableBundle::class.java) ?: error("нет CarrierConfigManager.overrideConfig")
        invoke(two, ccm, subId, values)
    }

    /** overrideConfig — системный API, обычному приложению он скрыт: ищем через HiddenApiBypass. */
    private fun method(name: String, vararg types: Class<*>): Method? =
        runCatching { CarrierConfigManager::class.java.getMethod(name, *types) }.getOrNull()
            ?: runCatching { HiddenApiBypass.getDeclaredMethod(CarrierConfigManager::class.java, name, *types) }.getOrNull()

    private fun invoke(m: Method, target: Any, vararg args: Any?) {
        try { m.invoke(target, *args) } catch (e: InvocationTargetException) { throw e.cause ?: e }
    }

    companion object {
        private const val TAG = "VolteBroker"
        private const val UI_AUTOMATION_ATTEMPTS = 5
        const val ARG_ID = "volte_request"
        val requests = ConcurrentHashMap<String, Request>()
    }
}
