package app.phoneapps.calls.incall

import android.content.Context
import android.util.Log
import java.io.File

/**
 * Сбой приложения не должен лишать человека звонка.
 *
 * Пока идёт звонок, в папке приложения лежит файл-метка, время которой обновляется раз в минуту. Кончились звонки — метки нет.
 * Если процесс умер посреди звонка (ошибка в коде, в нативной библиотеке, нехватка памяти), Android поднимает службу
 * заново и снова отдаёт ей тот же звонок. Свежая метка при запуске значит «прошлый раз кончился сбоем»: тогда звонок
 * показывает простой экран без Compose (SafeCallActivity) и простое уведомление, а запись и Telegram не включаются.
 * Так повторный сбой в том же месте не мешает ответить. Обработчик исключений для этого не годится: он не видит
 * падений нативного кода и убитых системой процессов.
 */
object CrashGuard {
    const val BEAT_MS = 60_000L
    private const val FRESH_MS = 3 * BEAT_MS
    private lateinit var mark: File

    /** Простой режим: прошлый процесс умер во время звонка. */
    @Volatile var safe = false
        private set

    /** При запуске процесса и ещё раз при запуске службы звонков (главный поток, один stat файла). */
    fun check(ctx: Context) {
        runCatching {
            mark = File(ctx.noBackupFilesDir, "call_alive")
            safe = fresh(System.currentTimeMillis(), mark.lastModified())
            if (safe) Log.w(CallService.TAG, "previous process died during a call: simple call screen")
        }
    }

    /** Звонок идёт: поставить метку или обновить её время. */
    fun beat() { runCatching { if (!mark.createNewFile()) mark.setLastModified(System.currentTimeMillis()) } }

    /** Звонков больше нет. */
    fun clear() { runCatching { mark.delete() }; safe = false }

    /** Человек сам попросил обычный экран. Метка остаётся: упадёт снова — опять будет простой. */
    fun leave() { safe = false }

    /** modified == 0 — метки нет. Метка из будущего (часы перевели назад) не считается. */
    fun fresh(now: Long, modified: Long) = modified > 0 && now - modified in 0..FRESH_MS
}

/** Выполнить часть обработки звонка так, чтобы её ошибка не уронила приложение и не сорвала остальное. */
internal inline fun guard(what: String, body: () -> Unit) {
    try { body() } catch (t: Throwable) { Log.e(CallService.TAG, "guard: " + what, t) }
}
