package om.hisn

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import om.hisn.core.Upstream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress

/**
 * يرسل أسئلة DNS المسموحة لخادم خارجي بمقبس UDP "محمي" (يطلع خارج النفق حتى ما يرجع لنا).
 * الخوادم: Cloudflare للعائلات (يحجب الإباحي كطبقة ثانية) أو خوادم شبكة الجهاز.
 */
class SocketUpstream(private val vpn: VpnService, private val useFamily: () -> Boolean) : Upstream {

    private val family = listOf("1.1.1.3", "1.0.0.3").map { InetAddress.getByName(it) }
    @Volatile private var netDns: List<InetAddress> = emptyList()
    @Volatile private var netDnsAt = 0L

    private fun networkDns(): List<InetAddress> {
        val now = System.currentTimeMillis()
        if (now - netDnsAt < 30_000) return netDns
        val cm = vpn.getSystemService(ConnectivityManager::class.java)!!
        val list = ArrayList<InetAddress>()
        @Suppress("DEPRECATION")
        for (n in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(n) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
            val lp = cm.getLinkProperties(n) ?: continue
            list.addAll(lp.dnsServers)
        }
        // نفضّل IPv4 أول (أضمن)، وما نكرر
        netDns = list.distinct().sortedBy { if (it is Inet4Address) 0 else 1 }
        netDnsAt = now
        return netDns
    }

    private fun servers(): List<InetAddress> =
        if (useFamily()) family else networkDns().ifEmpty { family }

    override fun query(message: ByteArray): ByteArray? {
        if (message.size < 12) return null
        for (server in servers().take(3)) {
            try {
                DatagramSocket().use { s ->
                    if (!vpn.protect(s)) return@use
                    s.soTimeout = 2500
                    s.send(DatagramPacket(message, message.size, server, 53))
                    val buf = ByteArray(4096)
                    val p = DatagramPacket(buf, buf.size)
                    s.receive(p)
                    // نتأكد إن الرد لنفس السؤال
                    if (p.length >= 12 && buf[0] == message[0] && buf[1] == message[1]) {
                        return buf.copyOf(p.length)
                    }
                }
            } catch (_: Exception) {
                // نجرب الخادم اللي بعده
            }
        }
        return null
    }
}
