package app.phoneapps.calls.tg

import android.content.Context
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class TgException(val code: Int, override val message: String) : Exception(message)

/**
 * Один клиент TDLib (официальная библиотека Telegram). Создаётся только по требованию и закрывается после простоя.
 * Журнал TDLib выключен (ничего не пишет ни в logcat, ни в файлы). База: noBackupFilesDir/tg/td, зашифрована ключом из [TgSecrets].
 */
internal class TgSession(private val ctx: Context, private val onAuth: (TdApi.AuthorizationState) -> Unit) {
    @Volatile private var client: Client? = null
    /** Последнее состояние входа от TDLib; null — клиента нет или он только создаётся. */
    private val _auth = MutableStateFlow<TdApi.AuthorizationState?>(null)
    val auth: StateFlow<TdApi.AuthorizationState?> = _auth
    /** Закрываем сами (простой, выключатель) — это не потеря входа. */
    @Volatile var closingOnPurpose = false
    @Volatile var nativeMissing = false; private set

    val running get() = client != null

    /** false — нет api_id или libtdjni.so не загрузилась (не та архитектура процессора). */
    @Synchronized fun ensureStarted(): Boolean {
        if (client != null) return true
        if (nativeMissing || !TgSecrets.exists(ctx)) return false
        try {
            Client.execute(TdApi.SetLogVerbosityLevel(0))
            Client.execute(TdApi.SetLogStream(TdApi.LogStreamEmpty()))
        } catch (e: LinkageError) {
            nativeMissing = true; return false
        } catch (_: Throwable) {
        }
        closingOnPurpose = false
        _auth.value = null
        client = try {
            Client.create({ onUpdate(it) }, { }, { })
        } catch (e: LinkageError) {
            nativeMissing = true; null
        }
        return client != null
    }

    private fun onUpdate(obj: TdApi.Object) {
        if (obj !is TdApi.UpdateAuthorizationState) return
        val st = obj.authorizationState
        if (st is TdApi.AuthorizationStateWaitTdlibParameters) sendParameters()
        if (st is TdApi.AuthorizationStateClosed) synchronized(this) { client = null }
        _auth.value = st
        onAuth(st)
    }

    private fun sendParameters() {
        val s = TgSecrets.load(ctx)
        if (s == null) { close(); return }
        val dir = TgFiles.tdlib(ctx).apply { mkdirs() }
        val p = TdApi.SetTdlibParameters().apply {
            useTestDc = false
            databaseDirectory = dir.path
            filesDirectory = File(dir, "files").path
            databaseEncryptionKey = s.dbKey
            // Минимум: только сессия входа, без сообщений, чатов и файлов.
            useFileDatabase = false
            useChatInfoDatabase = false
            useMessageDatabase = false
            useSecretChats = false
            apiId = s.apiId
            apiHash = s.apiHash
            systemLanguageCode = "ru"
            deviceModel = "Android"
            systemVersion = Build.VERSION.RELEASE ?: ""
            applicationVersion = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "1.0"
        }
        // Первое обновление может прийти раньше, чем Client.create() вернулся: ждём конца ensureStarted (тот же монитор).
        val c = synchronized(this) { client } ?: return
        c.send(p) { r -> if (r is TdApi.Error) TgLookup.onSessionError(r.code, r.message) }
    }

    suspend fun <T : TdApi.Object> send(fn: TdApi.Function<T>): T = suspendCancellableCoroutine { cont ->
        val c = client
        if (c == null) {
            cont.resumeWithException(TgException(503, "NOT_STARTED")); return@suspendCancellableCoroutine
        }
        c.send(fn, { r ->
            if (!cont.isActive) return@send
            if (r is TdApi.Error) cont.resumeWithException(TgException(r.code, r.message ?: ""))
            else @Suppress("UNCHECKED_CAST") cont.resume(r as T)
        }, { e -> if (cont.isActive) cont.resumeWithException(e) })
    }

    /** Мягко закрыть (сессия на сервере остаётся, вход не теряется). */
    fun close() {
        val c = client ?: return
        closingOnPurpose = true
        runCatching { c.send(TdApi.Close()) { } }
    }

    /** Выйти из аккаунта на сервере (TDLib сама удалит свою базу). */
    fun logOut() {
        val c = client ?: return
        closingOnPurpose = true
        runCatching { c.send(TdApi.LogOut()) { } }
    }
}
