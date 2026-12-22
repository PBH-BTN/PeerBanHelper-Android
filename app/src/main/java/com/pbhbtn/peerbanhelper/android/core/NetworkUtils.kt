package com.pbhbtn.peerbanhelper.android.core

import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

object NetworkUtils {

    /**
     * Returns the first non-loopback site-local IPv4 address (typically Wi-Fi LAN IP),
     * or "127.0.0.1" if disconnected.
     */
    fun getLanIpv4Address(): String {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return "127.0.0.1"
            for (ni in interfaces.toList()) {
                if (!ni.isUp || ni.isLoopback) continue
                for (addr in ni.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        return addr.hostAddress ?: continue
                    }
                }
            }
        } catch (_: Exception) {
            // Fall through to loopback
        }
        return "127.0.0.1"
    }

    /**
     * Checks whether a local TCP port (e.g. PeerBanHelper WebUI 9898) is accepting connections.
     */
    fun isLocalPortOpen(port: Int, timeoutMs: Int = 500): Boolean {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress("127.0.0.1", port), timeoutMs)
                true
            }
        } catch (_: Exception) {
            false
        }
    }
}
