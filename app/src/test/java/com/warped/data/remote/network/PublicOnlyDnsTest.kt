package com.warped.data.remote.network

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.net.InetAddress

class PublicOnlyDnsTest {

    private fun isPublic(ip: String): Boolean =
        PublicOnlyDns.isPublicAddress(InetAddress.getByName(ip))

    @Test
    fun `blocks loopback, private, link-local, CGNAT, multicast and IPv6 ULA`() {
        val blocked = listOf(
            "0.0.0.0",
            "127.0.0.1",
            "127.255.255.254",
            "10.0.0.1",
            "172.16.0.1",
            "172.31.255.254",
            "192.168.1.1",
            "100.64.0.1",
            "100.127.255.254",
            "169.254.169.254",
            "224.0.0.1",
            "240.0.0.1",
            "::1",
            "::",
            "fe80::1",
            "fc00::1",
            "fd12:3456:789a::1",
            "ff02::1",
            "::ffff:127.0.0.1",
            "::ffff:10.0.0.5",
            "::ffff:169.254.169.254",
            "::ffff:192.168.0.1",
            "2001:db8::1",
        )
        for (ip in blocked) {
            assertThat(isPublic(ip)).isFalse()
        }
    }

    @Test
    fun `allows public IPv4 and IPv6 addresses`() {
        val allowed = listOf(
            "1.1.1.1",
            "8.8.8.8",
            "93.184.216.34",
            "172.15.0.1",
            "172.32.0.1",
            "2606:4700:4700::1111",
        )
        for (ip in allowed) {
            assertThat(isPublic(ip)).isTrue()
        }
    }
}
