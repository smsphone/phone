package app.phoneapps.calls.peer

import android.app.NotificationManager
import android.app.job.JobScheduler
import android.content.Context
import android.util.Base64
import app.phoneapps.calls.Graph
import app.phoneapps.calls.screen.MissedCallReceiver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * До версии 0.12 «Компьютер» жил в звонилке. Теперь он в «Сообщениях»: один раз после обновления
 * убираем старые ключ, адреса, очереди, задачу повторной отправки и канал уведомлений «Связь с компьютером».
 *
 * Два шага:
 * - migrate — сразу и синхронно (его зовёт и приёмник пропущенных): переносим номер последнего отправленного
 *   пропущенного (больший из старого и нового), отменяем старую задачу, удаляем очереди и канал;
 * - cleanup — в фоне: старый телефон ещё числится на сервере, поэтому пробуем отключить его там
 *   (зашифрованный /api/v1/unpair старым ключом, не дольше 8 секунд), потом стираем старые ключ и адреса.
 *   Сервер недоступен — всё равно стираем: на сервере старый телефон можно отключить из браузера.
 */
object LegacyPc {
    private const val OLD_PREFS = "pc_link"
    private const val OLD_SEND_JOB = 7301
    private const val OLD_CHANNEL = "pc_remote"
    private const val UNPAIR = "/api/v1/unpair"
    private val running = AtomicBoolean(false)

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

    /** Полная уборка; сеть — в фоне, старт приложения не ждёт. */
    fun cleanup(ctx: Context) {
        val app = ctx.applicationContext
        migrate(app)
        val flags = app.getSharedPreferences("migrations", Context.MODE_PRIVATE)
        if (flags.getBoolean("pc_removed", false) || !running.compareAndSet(false, true)) return
        Graph.scope.launch(Dispatchers.IO) {
            try {
                val old = app.getSharedPreferences(OLD_PREFS, Context.MODE_PRIVATE)
                val key = old.getString("key", null)?.let { runCatching { unb64(it) }.getOrNull() }
                val device = old.getString("device", null)
                val urls = listOfNotNull(old.getString("url_lan", null), old.getString("url_vpn", null)).filter { it.isNotEmpty() }
                if (key != null && key.size == 32 && device != null) {
                    withTimeoutOrNull(8_000) { for (u in urls) if (runCatching { unpair(u, device, key) }.getOrDefault(false)) break }
                }
                old.edit().clear().commit()
                app.deleteSharedPreferences(OLD_PREFS)
                flags.edit().putBoolean("pc_removed", true).apply()
            } finally { running.set(false) }
        }
    }

    /** Старый конверт phonepc1: {"d", "n", "c"}, AES-256-GCM с AAD «phonepc1 <путь>», внутри {"ts"}. true — сервер ответил 200. */
    private fun unpair(base: String, device: String, key: ByteArray): Boolean {
        val url = URL(base + UNPAIR)
        val addrs = InetAddress.getAllByName(url.host.trim('[', ']'))
        // Только свой сервер в домашней сети или VPN, как и раньше.
        if (addrs.isEmpty() || addrs.any { !(it is Inet4Address || it is Inet6Address) || !privateIp(it.address) }) return false
        val nonce = ByteArray(12).also(SecureRandom()::nextBytes)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce)); updateAAD("phonepc1 $UNPAIR".toByteArray())
        }.doFinal(JSONObject().put("ts", System.currentTimeMillis()).toString().toByteArray())
        val body = JSONObject().put("d", device).put("n", b64(nonce)).put("c", b64(c)).toString().toByteArray()
        return if (url.protocol == "https") httpsPost(url, body, device) else plainPost(url, addrs[0], body, device)
    }

    private fun httpsPost(url: URL, body: ByteArray, device: String): Boolean {
        val c = url.openConnection() as HttpURLConnection
        return try {
            c.connectTimeout = 3000; c.readTimeout = 3000; c.requestMethod = "POST"; c.doOutput = true; c.instanceFollowRedirects = false
            c.setFixedLengthStreamingMode(body.size)
            c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("X-Phonepc-Device", device)
            c.outputStream.use { it.write(body) }
            c.responseCode == 200
        } finally { c.disconnect() }
    }

    /**
     * Старый адрес в домашней сети — обычный HTTP, а HttpURLConnection звонилке открытый HTTP больше не разрешает
     * (network_security_config). Один запрос к уже проверенному частному адресу пишем в сокет сами.
     */
    private fun plainPost(url: URL, addr: InetAddress, body: ByteArray, device: String): Boolean {
        val port = if (url.port > 0) url.port else 80
        Socket().use { s ->
            s.connect(InetSocketAddress(addr, port), 3000); s.soTimeout = 3000
            val host = url.host + (if (url.port > 0) ":${url.port}" else "")
            val head = "POST ${url.path} HTTP/1.1\r\nHost: $host\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\n" +
                "X-Phonepc-Device: $device\r\nConnection: close\r\n\r\n"
            s.getOutputStream().apply { write(head.toByteArray()); write(body); flush() }
            val status = s.getInputStream().bufferedReader().readLine().orEmpty()
            return status.split(' ').getOrNull(1) == "200"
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
