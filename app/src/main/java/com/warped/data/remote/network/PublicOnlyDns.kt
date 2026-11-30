package com.warped.data.remote.network

import okhttp3.Dns
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * SSRF-hardened [Dns] implementation that resolves hostnames once and rejects
 * any non-public IP address (loopback, any-local, RFC1918 private, CGNAT,
 * link-local, IPv6 ULA, multicast, reserved, and IPv4-mapped IPv6 addresses
 * pointing to non-public IPv4 ranges).
 *
 * Returning the validated [InetAddress] list directly from [lookup] binds
 * OkHttp's socket connect step to the checked addresses, closing DNS-rebinding
 * TOCTOU windows.
 */
object PublicOnlyDns : Dns {

    override fun lookup(hostname: String): List<InetAddress> {
        val addresses = Dns.SYSTEM.lookup(hostname)
        if (addresses.isEmpty()) {
            throw UnknownHostException("No DNS records for host: $hostname")
        }
        val publicOnly = addresses.filter { isPublicAddress(it) }
        if (publicOnly.isEmpty() || publicOnly.size != addresses.size) {
            throw UnknownHostException("Blocked non-public address for host: $hostname")
        }
        return publicOnly
    }

    internal fun isPublicAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress ||
            addr.isLoopbackAddress ||
            addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress ||
            addr.isMulticastAddress
        ) {
            return false
        }
        return when (addr) {
            is Inet4Address -> isPublicIpv4(addr.address)
            is Inet6Address -> isPublicIpv6(addr.address)
            else -> false
        }
    }

    private fun isPublicIpv4(bytes: ByteArray): Boolean {
        if (bytes.size != 4) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        return when {
            b0 == 0 -> false // 0.0.0.0/8 ("this" network)
            b0 == 10 -> false // 10.0.0.0/8 (RFC 1918)
            b0 == 100 && b1 in 64..127 -> false // 100.64.0.0/10 (CGNAT RFC 6598)
            b0 == 127 -> false // 127.0.0.0/8 (loopback)
            b0 == 169 && b1 == 254 -> false // 169.254.0.0/16 (link-local / cloud metadata)
            b0 == 172 && b1 in 16..31 -> false // 172.16.0.0/12 (RFC 1918)
            b0 == 192 && b1 == 0 && b2 == 0 -> false // 192.0.0.0/24 (IETF protocol assignments)
            b0 == 192 && b1 == 0 && b2 == 2 -> false // 192.0.2.0/24 (TEST-NET-1)
            b0 == 192 && b1 == 168 -> false // 192.168.0.0/16 (RFC 1918)
            b0 == 198 && b1 in 18..19 -> false // 198.18.0.0/15 (benchmark)
            b0 == 198 && b1 == 51 && b2 == 100 -> false // 198.51.100.0/24 (TEST-NET-2)
            b0 == 203 && b1 == 0 && b2 == 113 -> false // 203.0.113.0/24 (TEST-NET-3)
            b0 >= 224 -> false // multicast (224/4), reserved (240/4), broadcast
            else -> true
        }
    }

    private fun isPublicIpv6(bytes: ByteArray): Boolean {
        if (bytes.size != 16) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        // IPv4-mapped IPv6 (::ffff:0:0/96) or IPv4-compatible (::/96)
        val first10Zero = (0..9).all { bytes[it].toInt() == 0 }
        if (first10Zero && (bytes[10].toInt() and 0xFF) == 0xFF && (bytes[11].toInt() and 0xFF) == 0xFF) {
            return isPublicIpv4(bytes.copyOfRange(12, 16))
        }
        if (first10Zero && bytes[10].toInt() == 0 && bytes[11].toInt() == 0) {
            // :: (unspecified), ::1 (loopback), or IPv4-compatible ::w.x.y.z
            return false
        }
        // Unique Local Address fc00::/7
        if ((b0 and 0xFE) == 0xFC) return false
        // Link-local fe80::/10
        if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return false
        // Multicast ff00::/8
        if (b0 == 0xFF) return false
        // NAT64 well-known prefix 64:ff9b::/96 embedding IPv4
        if (b0 == 0x00 && b1 == 0x64 && (bytes[2].toInt() and 0xFF) == 0xFF && (bytes[3].toInt() and 0xFF) == 0x9B &&
            (4..11).all { bytes[it].toInt() == 0 }
        ) {
            return isPublicIpv4(bytes.copyOfRange(12, 16))
        }
        // Documentation 2001:db8::/32
        if (b0 == 0x20 && b1 == 0x01 && (bytes[2].toInt() and 0xFF) == 0x0D && (bytes[3].toInt() and 0xFF) == 0xB8) {
            return false
        }
        return true
    }
}
