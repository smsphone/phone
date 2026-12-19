package app.phoneapps.calls.peer

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Base64
import app.phoneapps.calls.BuildConfig
import app.phoneapps.calls.R
import androidx.core.app.NotificationCompat
import app.phoneapps.calls.screen.MissedCallReceiver
import org.json.JSONObject
import java.io.File
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * До версии 0.12 «Компьютер» жил в звонилке. Теперь он в «Сообщениях»: один раз после обновления
 * убираем старые ключ, адреса, очереди, задачу повторной отправки и канал уведомлений «Связь с компьютером».
 *
 * Два шага:
 * - migrate — сразу и синхронно (его зовёт и приёмник пропущенных): переносим номер последнего отправленного
 *   пропущенного (больший из старого и нового), отменяем старую задачу, удаляем очереди и канал;
 * - cleanup — ставит задачу JobScheduler (LegacyPcJob, нужна сеть): она отключает старый телефон на сервере
 *   зашифрованным /api/v1/unpair старым ключом (не дольше 30 секунд на адрес, вместе с DNS и соединением).
 *   Старый телефон часто — владелец сервера, и пока он там числится, управлять телефонами с другого нельзя.
 *   Поэтому при неудаче (сервер выключен, другая сеть, 421) ключ НЕ стираем: задача повторяется с нарастающей
 *   паузой. Сервер ответил 200 или 401 auth (он этот телефон уже не знает) — стираем ключ и адреса.
 *   Через 30 дней неудач сдаёмся: сервер сам права не передаёт, поэтому один раз показываем уведомление, как
 *   отключить старый телефон на сервере (tools/devices.js remove <id>), и только потом стираем ключ.
 */
object LegacyPc {
    private const val OLD_PREFS = "pc_link"
    private const val OLD_SEND_JOB = 7301
    private const val OLD_CHANNEL = "pc_remote"
    private const val UNPAIR = "/api/v1/unpair"
    internal const val JOB_ID = 7303
    private const val GIVE_UP_MS = 30L * 24 * 3600_000
    private const val ATTEMPT_MS = 30_000L
    private const val NOTICE_CHANNEL = "pc_legacy"
    private const val NOTICE_ID = 7304

    /** Быстрая часть: безопасно звать из любого потока и сколько угодно раз. */
    @Synchronized
    fun migrate(ctx: Context) {
        val flags = ctx.getSharedPreferences("migrations", Context.MODE_PRIVATE)
        if (flags.getBoolean("pc_migrated", false) || flags.getBoolean("pc_removed", false)) return
        val old = ctx.getSharedPreferences(OLD_PREFS, Context.MODE_PRIVATE)
        // Номер последнего отправленного пропущенного: берём больший, чтобы ничего не ушло на ПК второй раз.
        val oldId = old.getLong(MissedCallReceiver.MISSED_SENT_ID, 0)
        val pf = ctx.getSharedPreferences(MissedCallReceiver.MISSED_PREFS, Context.MODE_PRIVATE)
        if (oldId > pf.getLong(MissedCallReceiver.MISSED_SENT_ID, 0)) pf.edit().putLong(MissedCallReceiver.MISSED_SENT_ID, oldId).commit()
        for (name in listOf("pc_queue.json", "pc_queue.json.tmp", "pc_sync.json", "pc_done.json")) File(ctx.noBackupFilesDir, name).delete()
        ctx.getSystemService(JobScheduler::class.java)?.cancel(OLD_SEND_JOB)
        ctx.getSystemService(NotificationManager::class.java)?.deleteNotificationChannel(OLD_CHANNEL)
        flags.edit().putBoolean("pc_migrated", true).commit()
    }

    /** При запуске приложения: перенос и, если старый ключ ещё есть, задача отключения на сервере. */
    fun cleanup(ctx: Context) {
        if (BuildConfig.DEMO) return
        val app = ctx.applicationContext
        migrate(app)
        if (removed(app)) return
        val old = app.getSharedPreferences(OLD_PREFS, Context.MODE_PRIVATE)
        if (credentials(old) == null) { wipe(app); return } // отключать на сервере нечего
        if (old.getLong("unpair_since", 0) == 0L) old.edit().putLong("unpair_since", System.currentTimeMillis()).commit()
        val js = app.getSystemService(JobScheduler::class.java) ?: return
        if (js.getPendingJob(JOB_ID) != null) return
        runCatching { js.schedule(JobInfo.Builder(JOB_ID, ComponentName(app, LegacyPcJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setBackoffCriteria(5 * 60_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            .build()) }
    }

    private fun removed(ctx: Context) = ctx.getSharedPreferences("migrations", Context.MODE_PRIVATE).getBoolean("pc_removed", false)

    private class Old(val key: ByteArray, val device: String, val urls: List<String>)

    private fun credentials(old: android.content.SharedPreferences): Old? {
        val key = old.getString("key", null)?.let { runCatching { unb64(it) }.getOrNull() }?.takeIf { it.size == 32 } ?: return null
        val device = old.getString("device", null) ?: return null
        val urls = listOfNotNull(old.getString("url_lan", null), old.getString("url_vpn", null)).filter { it.isNotEmpty() }
        return if (urls.isEmpty()) null else Old(key, device, urls)
    }

    /**
     * Одна попытка (из LegacyPcJob, не на главном потоке). true — с этим покончено (сервер забыл телефон, ключа нет
     * или прошло 30 дней), false — повторить позже.
     */
    internal fun attempt(ctx: Context): Boolean {
        if (removed(ctx)) return true
        val old = ctx.getSharedPreferences(OLD_PREFS, Context.MODE_PRIVATE)
        val cred = credentials(old) ?: run { wipe(ctx); return true }
        // Каждый адрес — со своим сроком: DNS и connect у Java сроку не подчиняются, поэтому запрос идёт в отдельном
        // потоке, а по истечении срока мы его бросаем. Поток сам доживёт до своих таймаутов и, если сервер всё-таки
        // ответил «забыл», сам сотрёт ключ.
        for (u in cred.urls) {
            val done = withDeadline(ATTEMPT_MS) {
                val gone = runCatching { unpair(u, cred.device, cred.key) }.getOrDefault(false)
                if (gone) wipe(ctx)
                gone
            } == true
            if (done || removed(ctx)) return true
        }
        val since = old.getLong("unpair_since", 0).takeIf { it > 0 } ?: System.currentTimeMillis()
        if (System.currentTimeMillis() - since > GIVE_UP_MS) { giveUpNotice(ctx, cred.device); wipe(ctx); return true }
        return false
    }

    /** Один раз (ключ сразу после этого стирается): сервер всё ещё числит старый телефон, убрать его можно только там. */
    private fun giveUpNotice(ctx: Context, device: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(NOTICE_CHANNEL, "Связь с компьютером", NotificationManager.IMPORTANCE_DEFAULT))
        val text = "На сервере выполните: node tools/devices.js remove $device"
        runCatching {
            nm.notify(NOTICE_ID, NotificationCompat.Builder(ctx, NOTICE_CHANNEL).setSmallIcon(R.drawable.ic_stat_call)
                .setContentTitle("Старая связь с компьютером не отключена").setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText("Старая связь с компьютером не отключена. $text"))
                .setAutoCancel(true).build())
        } // нет разрешения на уведомления — SecurityException не роняет задачу
    }

    @Synchronized
    private fun wipe(ctx: Context) {
        ctx.getSharedPreferences(OLD_PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        ctx.deleteSharedPreferences(OLD_PREFS)
        ctx.getSharedPreferences("migrations", Context.MODE_PRIVATE).edit().putBoolean("pc_removed", true).commit()
    }

    private fun <T> withDeadline(ms: Long, block: () -> T): T? {
        val out = AtomicReference<T?>()
        val t = Thread({ runCatching { out.set(block()) } }, "legacy-pc").apply { isDaemon = true; start() }
        t.join(ms)
        return out.get()
    }

    /**
     * Старый конверт phonepc1: {"d", "n", "c"}, AES-256-GCM с AAD «phonepc1 <путь>», внутри {"ts"}.
     * true — сервер этот телефон больше не знает: ответил 200 (отключил) или 401 auth (отключён раньше: из браузера, командой).
     * Имя сервера проверяется один раз, и соединение идёт именно на проверенный адрес (иначе ответ DNS мог бы
     * смениться между проверкой и соединением). Для https имя остаётся для SNI и проверки сертификата.
     */
    private fun unpair(base: String, device: String, key: ByteArray): Boolean {
        val url = URL(base + UNPAIR)
        if (url.protocol != "http" && url.protocol != "https") return false
        val addrs = InetAddress.getAllByName(url.host.trim('[', ']'))
        // Только свой сервер в домашней сети или VPN, как и раньше.
        if (addrs.isEmpty() || addrs.any { !(it is Inet4Address || it is Inet6Address) || !privateIp(it.address) }) return false
        val nonce = ByteArray(12).also(SecureRandom()::nextBytes)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce)); updateAAD("phonepc1 $UNPAIR".toByteArray())
        }.doFinal(JSONObject().put("ts", System.currentTimeMillis()).toString().toByteArray())
        val body = JSONObject().put("d", device).put("n", b64(nonce)).put("c", b64(c)).toString().toByteArray()
        return post(url, addrs[0], body, device)
    }

    /**
     * Один запрос к уже проверенному адресу, сокет пишем сами: HttpURLConnection сам заново разрешил бы имя,
     * а открытый HTTP звонилке не разрешён (network_security_config). https — TLS поверх этого сокета, с SNI
     * и проверкой сертификата по имени сервера (как у HttpsURLConnection).
     */
    private fun post(url: URL, addr: InetAddress, body: ByteArray, device: String): Boolean {
        val tls = url.protocol == "https"
        val port = if (url.port > 0) url.port else if (tls) 443 else 80
        val host = url.host.trim('[', ']')
        val raw = Socket()
        raw.use {
            raw.connect(InetSocketAddress(addr, port), 3000); raw.soTimeout = 3000
            val s: Socket = if (!tls) raw else {
                val ssl = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(raw, host, port, true) as SSLSocket
                ssl.startHandshake()
                if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, ssl.session)) return false
                ssl
            }
            s.use {
                val head = "POST ${url.path} HTTP/1.1\r\nHost: ${url.host}${if (url.port > 0) ":${url.port}" else ""}\r\n" +
                    "Content-Type: application/json\r\nContent-Length: ${body.size}\r\nX-Phonepc-Device: $device\r\nConnection: close\r\n\r\n"
                s.getOutputStream().apply { write(head.toByteArray()); write(body); flush() }
                // Connection: close — читаем ответ целиком (он маленький), но не больше 16 КБ.
                val buf = java.io.ByteArrayOutputStream()
                val input = s.getInputStream(); val chunk = ByteArray(4096)
                while (buf.size() < 16 * 1024) { val n = input.read(chunk); if (n < 0) break; buf.write(chunk, 0, n) }
                val text = buf.toByteArray().decodeToString()
                val status = text.substringBefore("\r\n").split(' ').getOrNull(1)
                val error = runCatching { JSONObject(text.substringAfter("\r\n\r\n")).optString("error") }.getOrNull()
                return status == "200" || (status == "401" && error == "auth")
            }
        }
    }

    /** Частные IPv4, CGNAT (Tailscale), loopback; IPv6 — loopback и ULA. */
    private fun privateIp(b: ByteArray): Boolean = when (b.size) {
        4 -> {
            val a = b[0].toInt() and 0xFF; val c = b[1].toInt() and 0xFF
            a == 10 || (a == 172 && c in 16..31) || (a == 192 && c == 168) || (a == 100 && c in 64..127) || a == 127
        }
        16 -> ((0 until 15).all { b[it] == 0.toByte() } && b[15] == 1.toByte()) || (b[0].toInt() and 0xFE) == 0xFC
        else -> false
    }

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    private fun unb64(s: String) = Base64.decode(s.trimEnd('='), Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
}

/** Повтор отключения старого «Компьютера» на сервере (см. LegacyPc): сеть есть — пробуем, неудача — пауза растёт. */
class LegacyPcJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread {
            val done = runCatching { LegacyPc.attempt(applicationContext) }.getOrDefault(false)
            jobFinished(params, !done)
        }.start()
        return true
    }
    override fun onStopJob(params: JobParameters) = true
}
