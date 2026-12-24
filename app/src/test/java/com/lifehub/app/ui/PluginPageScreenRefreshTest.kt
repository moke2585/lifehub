package com.lifehub.app.ui

import com.lifehub.pluginapi.PluginRefreshRequest
import org.junit.Assert.assertEquals
import org.junit.Test

class PluginPageScreenRefreshTest {

    @Test
    fun localSourceRefreshWinsOverDataRevision() {
        val local = PluginRefreshRequest(sourceIds = listOf("board"))

        val resolved = resolvePageRefreshRequest(
            localRefreshChanged = true,
            localRequest = local,
            dataRevisionChanged = true,
        )

        assertEquals(local, resolved)
    }

    @Test
    fun localEmptySourceRefreshStaysWholePage() {
        val local = PluginRefreshRequest(sourceIds = emptyList(), append = false)

        val resolved = resolvePageRefreshRequest(
            localRefreshChanged = true,
            localRequest = local,
            dataRevisionChanged = false,
        )

        assertEquals(local, resolved)
    }

    @Test
    fun externalRevisionTriggersWholePageRefresh() {
        val staleLocal = PluginRefreshRequest(sourceIds = listOf("board"))

        val resolved = resolvePageRefreshRequest(
            localRefreshChanged = false,
            localRequest = staleLocal,
            dataRevisionChanged = true,
        )

        assertEquals(PluginRefreshRequest.ALL, resolved)
    }

    @Test
    fun initialCompositionKeepsInitialRequest() {
        assertEquals(
            PluginRefreshRequest.ALL,
            resolvePageRefreshRequest(
                localRefreshChanged = false,
                localRequest = PluginRefreshRequest.ALL,
                dataRevisionChanged = false,
            ),
        )
    }
}
