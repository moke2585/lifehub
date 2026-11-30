package com.lifehub.app.plugin.apk

import com.lifehub.app.FakePluginStorage
import com.lifehub.pluginapi.PluginApkProtocol
import com.lifehub.pluginapi.PluginDataSnapshot
import kotlinx.serialization.decodeFromString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TravelApkMigrationTest {

    private val pluginId = TravelApkMigration.PLUGIN_ID

    @Test
    fun `未安装 APK 时不迁移`() {
        val state = FakeState()
        var imported: String? = null
        val migration = migration(
            state = state,
            host = FakePluginStorage(),
            installed = { null },
            exportPayload = { emptySnapshot() },
            importPayload = { payload ->
                imported = payload
                Result.success(Unit)
            },
        )

        val outcome = migration.migrateIfNeeded().getOrThrow()

        assertFalse(outcome.changed)
        assertNull(imported)
        assertNull(state.read(pluginId))
    }

    @Test
    fun `宿主有数据时导入快照并标记就绪`() {
        val state = FakeState()
        val host = FakePluginStorage().apply {
            insert("travel_places", "{\"id\":\"110000\"}", "110000")
            insert("travel_reviews", "{\"id\":\"r1\"}", "r1")
        }
        var imported: String? = null
        val migration = migration(
            state = state,
            host = host,
            installed = { 100L },
            exportPayload = { emptySnapshot() },
            importPayload = { payload ->
                imported = payload
                Result.success(Unit)
            },
        )

        val outcome = migration.migrateIfNeeded().getOrThrow()

        assertTrue(outcome.changed)
        assertEquals(2, outcome.recordCount)
        val snapshot = PluginApkProtocol.json.decodeFromString<PluginDataSnapshot>(
            requireNotNull(imported),
        )
        assertEquals(pluginId, snapshot.pluginId)
        assertEquals(3, snapshot.dataSchemaVersion)
        assertEquals(2, snapshot.recordCount)
        assertEquals(100L, state.read(pluginId))
    }

    @Test
    fun `宿主为空时直接标记就绪`() {
        val state = FakeState()
        var imported: String? = null
        val migration = migration(
            state = state,
            host = FakePluginStorage(),
            installed = { 200L },
            exportPayload = { emptySnapshot() },
            importPayload = { payload ->
                imported = payload
                Result.success(Unit)
            },
        )

        val outcome = migration.migrateIfNeeded().getOrThrow()

        assertTrue(outcome.changed)
        assertEquals(0, outcome.recordCount)
        assertNull(imported)
        assertEquals(200L, state.read(pluginId))
    }

    @Test
    fun `APK 已有数据时不覆盖`() {
        val state = FakeState()
        var imported: String? = null
        val migration = migration(
            state = state,
            host = FakePluginStorage().apply {
                insert("travel_places", "{\"id\":\"110000\"}", "110000")
            },
            installed = { 300L },
            exportPayload = {
                PluginApkProtocol.json.encodeToString(
                    PluginDataSnapshot(
                        pluginId = pluginId,
                        dataSchemaVersion = 3,
                        collections = listOf(
                            com.lifehub.pluginapi.PluginSnapshotCollection(
                                collection = "travel_places",
                                records = listOf(
                                    com.lifehub.pluginapi.PluginSnapshotRecord(
                                        id = "apk-place",
                                        payload = "{}",
                                    ),
                                ),
                            ),
                        ),
                    ),
                )
            },
            importPayload = { payload ->
                imported = payload
                Result.success(Unit)
            },
        )

        val outcome = migration.migrateIfNeeded().getOrThrow()

        assertTrue(outcome.changed)
        assertNull(imported)
        assertEquals(300L, state.read(pluginId))
    }

    @Test
    fun `超过 Binder 上限时失败且不标记`() {
        val state = FakeState()
        val host = FakePluginStorage()
        repeat(9) { index ->
            host.insert("travel_places", "x".repeat(64 * 1024), "place-$index")
        }
        val migration = migration(
            state = state,
            host = host,
            installed = { 400L },
            exportPayload = { emptySnapshot() },
            importPayload = { Result.success(Unit) },
        )

        val result = migration.migrateIfNeeded()

        assertTrue(result.isFailure)
        assertNull(state.read(pluginId))
    }

    @Test
    fun `首次安装时间变化后重新迁移`() {
        val state = FakeState()
        var installed = 500L
        val host = FakePluginStorage().apply {
            insert("travel_places", "{\"id\":\"110000\"}", "110000")
        }
        var importCount = 0
        val migration = migration(
            state = state,
            host = host,
            installed = { installed },
            exportPayload = { emptySnapshot() },
            importPayload = {
                importCount += 1
                Result.success(Unit)
            },
        )

        migration.migrateIfNeeded().getOrThrow()
        assertEquals(1, importCount)

        val repeat = migration.migrateIfNeeded().getOrThrow()
        assertFalse(repeat.changed)
        assertEquals(1, importCount)

        installed = 600L
        migration.migrateIfNeeded().getOrThrow()
        assertEquals(2, importCount)
        assertEquals(600L, state.read(pluginId))
    }

    @Test
    fun `已迁移后不再导出 APK 数据`() {
        val state = FakeState().apply { write(pluginId, 700L) }
        var exported = false
        val migration = migration(
            state = state,
            host = FakePluginStorage(),
            installed = { 700L },
            exportPayload = {
                exported = true
                emptySnapshot()
            },
            importPayload = { Result.success(Unit) },
        )

        val outcome = migration.migrateIfNeeded().getOrThrow()

        assertFalse(outcome.changed)
        assertFalse(exported)
    }

    private fun migration(
        state: MigrationStateStore,
        host: FakePluginStorage,
        installed: () -> Long?,
        exportPayload: () -> String?,
        importPayload: (String) -> Result<Unit>,
    ): TravelApkMigration = TravelApkMigration(
        state = state,
        storageFactory = { _, _ -> host },
        installedFirstInstallTime = installed,
        exportPayload = exportPayload,
        importPayload = importPayload,
    )

    private fun emptySnapshot(): String = PluginApkProtocol.json.encodeToString(
        PluginDataSnapshot(
            pluginId = pluginId,
            dataSchemaVersion = 3,
        ),
    )

    private class FakeState : MigrationStateStore {
        private val values = mutableMapOf<String, Long>()

        override fun read(pluginId: String): Long? = values[pluginId]

        override fun write(pluginId: String, firstInstallTime: Long) {
            values[pluginId] = firstInstallTime
        }
    }
}
