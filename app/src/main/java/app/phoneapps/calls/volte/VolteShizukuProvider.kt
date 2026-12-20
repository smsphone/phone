package app.phoneapps.calls.volte

import android.os.Bundle
import android.util.Log
import rikka.shizuku.ShizukuProvider

/**
 * ShizukuProvider, который сразу ставит задачу «включить VoLTE», когда Shizuku передаёт приложению связь с собой
 * (Shizuku запустился после перезагрузки или поднял процесс приложения).
 *
 * Зачем свой: фоновый процесс «Телефона» Android замораживает. Shizuku будит его только на время вызова call(),
 * и работа, отложенная в главный поток (обычный слушатель Shizuku), не успевает выполниться — процесс снова заморожен.
 * Задачу JobScheduler ставим синхронно, прямо в call(): её Android выполнит сам и разморозит процесс для неё.
 * Нужна ли замена, решает уже сама задача (Volte.apply), поэтому здесь только дешёвая проверка настройки.
 */
class VolteShizukuProvider : ShizukuProvider() {
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val r = super.call(method, arg, extras)
        if (method == METHOD_SEND_BINDER) runCatching {
            val ctx = context ?: return r
            if (ctx.getSharedPreferences(Volte.PREFS, 0).getBoolean("enabled", false)) VolteAuto.scheduleApply(ctx, 0)
        }.onFailure { Log.w("Volte", "sendBinder: $it") }
        return r
    }
}
