package com.lifehub.app.host

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 宿主设备服务 provider 的调用方解析：缓存命中、缓存为空时退回静态发现、都没有则拒绝。 */
class HostCallerAuthorizerTest {

    @Test
    fun prefersCachedDiscovery() {
        val authorizer = HostCallerAuthorizer(
            cachedLookup = { "cached" },
            staticLookup = { "static" },
        )

        assertEquals("cached", authorizer.pluginIdFor("com.lifehub.plugin.memo"))
    }

    @Test
    fun fallsBackToStaticDiscoveryWhenCacheIsEmpty() {
        val authorizer = HostCallerAuthorizer(
            cachedLookup = { null },
            staticLookup = { caller -> caller.takeIf { it.startsWith("com.lifehub.plugin.") } },
        )

        assertEquals(
            "com.lifehub.plugin.memo",
            authorizer.pluginIdFor("com.lifehub.plugin.memo"),
        )
    }

    @Test
    fun rejectsCallerUnknownToBothLookups() {
        val authorizer = HostCallerAuthorizer(
            cachedLookup = { null },
            staticLookup = { null },
        )

        assertNull(authorizer.pluginIdFor("com.example.spoof"))
    }
}
