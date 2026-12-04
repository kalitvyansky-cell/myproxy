package dev.school.warpproxy

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

sealed interface Status {
    data object Stopped : Status
    data object Starting : Status
    data class Running(val latencyMs: Long?) : Status
    data class Error(val message: String) : Status
}

object ProxyState {
    val status = MutableStateFlow<Status>(Status.Stopped)
    val log = MutableStateFlow<List<String>>(emptyList())
    fun addLog(line: String) { log.value = (log.value + line).takeLast(60) }
}

/**
 * Запускает ядро usque (Go, MASQUE/CONNECT-IP) как обычный дочерний процесс.
 * Бинарник собирается в CI под android и кладётся как libusque.so в jniLibs —
 * так Android разрешает его выполнить из nativeLibraryDir.
 * VpnService не используется: usque поднимает userspace-стек (gVisor netstack)
 * и отдаёт его как SOCKS5 / HTTP-прокси на loopback.
 */
class UsqueEngine(private val ctx: Context, private val store: SecureStore) {
    private val bin: String get() = File(ctx.applicationInfo.nativeLibraryDir, "libusque.so").absolutePath
    private val cfg = File(ctx.filesDir, "config.json") // временная расшифрованная копия
    private val procs = mutableListOf<Process>()

    fun registered() = store.hasAccount()

    /** Регистрирует бесплатный аккаунт Consumer WARP и прячет ключи в зашифрованное хранилище. */
    fun register() {
        cfg.delete()
        val p = ProcessBuilder(bin, "register", "-c", cfg.name)
            .directory(ctx.filesDir).redirectErrorStream(true).start()
        // на случай вопроса о согласии с ToS
        p.outputStream.use { it.write("y\ny\n".toByteArray()) }
        if (!p.waitFor(90, TimeUnit.SECONDS)) { p.destroyForcibly(); error("register: таймаут") }
        val out = p.inputStream.bufferedReader().readText()
        ProxyState.addLog(out.trim())
        if (!cfg.exists()) error("register не создал config.json: ${out.trim().takeLast(200)}")
        store.saveAccount(cfg.readBytes())
        cfg.delete()
    }

    fun start(s: Settings) {
        stop()
        val raw = store.loadAccount() ?: error("аккаунт не зарегистрирован")
        val json = JSONObject(String(raw))
        // Endpoint берётся из config.json (проверь имена полей в своей версии usque)
        json.put(if (':' in s.endpoint) "endpoint_v6" else "endpoint_v4", s.endpoint)
        cfg.writeText(json.toString())

        // ВАЖНО: имена флагов сверь с `libusque.so socks --help` для своей версии usque.
        val common = listOf("-c", cfg.name, "-b", "127.0.0.1", "--connect-port", s.port.toString(),
            "--sni-address", s.sni)
        val auth = if (s.user.isNotEmpty()) listOf("-u", s.user, "-w", s.pass) else emptyList()

        procs += launch("socks", listOf(bin, "socks") + common + listOf("-p", s.socksPort.toString()) + auth)
        if (s.httpEnabled) {
            procs += launch("http", listOf(bin, "http-proxy") + common + listOf("-p", s.httpPort.toString()) + auth)
        }
    }

    private fun launch(tag: String, cmd: List<String>): Process {
        val p = ProcessBuilder(cmd).directory(ctx.filesDir).redirectErrorStream(true).start()
        Thread {
            // читаем вывод, иначе буфер пайпа переполнится и процесс зависнет
            runCatching { p.inputStream.bufferedReader().forEachLine { ProxyState.addLog("[$tag] $it") } }
        }.apply { isDaemon = true }.start()
        return p
    }

    fun alive() = procs.isNotEmpty() && procs.all { it.isAlive }

    fun stop() {
        procs.forEach { it.destroy() }
        procs.forEach { if (!it.waitFor(2, TimeUnit.SECONDS)) it.destroyForcibly() }
        procs.clear()
        cfg.delete() // приватный ключ на диске в открытом виде не оставляем
    }
}
