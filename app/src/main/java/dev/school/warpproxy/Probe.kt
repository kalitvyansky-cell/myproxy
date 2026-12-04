package dev.school.warpproxy

import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.Socket

object Probe {
    /**
     * Делает SOCKS5 CONNECT на 1.1.1.1:443 через наш прокси и возвращает время в мс.
     * null — прокси не отвечает или туннель не поднят.
     */
    fun socks5(s: Settings): Long? {
        val t0 = System.nanoTime()
        try {
            Socket().use { sock ->
                sock.connect(InetSocketAddress("127.0.0.1", s.socksPort), 3000)
                sock.soTimeout = 8000
                val out = sock.getOutputStream()
                val inp = DataInputStream(sock.getInputStream())
                if (s.user.isEmpty()) {
                    out.write(byteArrayOf(5, 1, 0)); out.flush()
                    inp.readFully(ByteArray(2))
                } else {
                    out.write(byteArrayOf(5, 1, 2)); out.flush()
                    inp.readFully(ByteArray(2))
                    val u = s.user.toByteArray(); val p = s.pass.toByteArray()
                    out.write(byteArrayOf(1, u.size.toByte()) + u + byteArrayOf(p.size.toByte()) + p)
                    out.flush()
                    val r = ByteArray(2); inp.readFully(r)
                    if (r[1] != 0.toByte()) return null
                }
                // CONNECT 1.1.1.1:443
                out.write(byteArrayOf(5, 1, 0, 1, 1, 1, 1, 1, 0x01, 0xBB.toByte())); out.flush()
                val head = ByteArray(10); inp.readFully(head)
                if (head[1] != 0.toByte()) return null
            }
        } catch (e: Exception) {
            return null
        }
        return (System.nanoTime() - t0) / 1_000_000
    }
}
