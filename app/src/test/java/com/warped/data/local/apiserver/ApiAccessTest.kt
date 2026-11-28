package com.warped.data.local.apiserver

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class ApiAccessTest {

    @Test
    fun `no key configured means open access`() {
        assertThat(ApiAccess.isAuthorized(null, null)).isTrue()
        assertThat(ApiAccess.isAuthorized("Bearer anything", null)).isTrue()
    }

    @Test
    fun `bearer key must match exactly`() {
        assertThat(ApiAccess.isAuthorized("Bearer wpd-abc", "wpd-abc")).isTrue()
        assertThat(ApiAccess.isAuthorized("bearer wpd-abc", "wpd-abc")).isTrue()
        assertThat(ApiAccess.isAuthorized(null, "wpd-abc")).isFalse()
        assertThat(ApiAccess.isAuthorized("Bearer wpd-abd", "wpd-abc")).isFalse()
        assertThat(ApiAccess.isAuthorized("Bearer wpd-ab", "wpd-abc")).isFalse()
        assertThat(ApiAccess.isAuthorized("Basic wpd-abc", "wpd-abc")).isFalse()
        assertThat(ApiAccess.isAuthorized("wpd-abc", "wpd-abc")).isFalse()
        assertThat(ApiAccess.isAuthorized("Bearer ", "wpd-abc")).isFalse()
    }

    @Test
    fun `loopback mode only accepts loopback Host headers`() {
        assertThat(ApiAccess.isAllowedHost("127.0.0.1:8080", lanAccess = false)).isTrue()
        assertThat(ApiAccess.isAllowedHost("localhost", lanAccess = false)).isTrue()
        assertThat(ApiAccess.isAllowedHost("LOCALHOST:1", lanAccess = false)).isTrue()
        assertThat(ApiAccess.isAllowedHost("[::1]:8080", lanAccess = false)).isTrue()
        assertThat(ApiAccess.isAllowedHost(null, lanAccess = false)).isTrue()
        assertThat(ApiAccess.isAllowedHost("evil.example:8080", lanAccess = false)).isFalse()
        assertThat(ApiAccess.isAllowedHost("127.0.0.1.evil.example", lanAccess = false)).isFalse()
        assertThat(ApiAccess.isAllowedHost("192.168.1.5:8080", lanAccess = false)).isFalse()
    }

    @Test
    fun `LAN mode accepts any Host`() {
        assertThat(ApiAccess.isAllowedHost("192.168.1.5:8080", lanAccess = true)).isTrue()
    }
}
