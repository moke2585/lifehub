package com.lifehub.pluginapi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginStorageTransactionTest {

    @Test
    fun defaultTransactionRunsBlockAndReturnsResult() {
        val storage = InMemoryStorage()

        val result = storage.transaction {
            storage.insert("entries", """{"id":"e1"}""", "e1")
            42
        }

        assertEquals(42, result)
        assertEquals(1, storage.count("entries"))
    }

    @Test
    fun defaultTransactionPropagatesFailure() {
        val storage = InMemoryStorage()
        var invoked = false

        val error = runCatching {
            storage.transaction<Unit> {
                invoked = true
                error("boom")
            }
        }.exceptionOrNull()

        assertTrue(invoked)
        assertEquals("boom", error?.message)
    }

    private class InMemoryStorage : PluginStorage {
        private val records = linkedMapOf<Pair<String, String>, PluginRecord>()

        override fun insert(collection: String, payload: String, id: String?): PluginRecord {
            val recordId = id ?: "generated-${records.size + 1}"
            val record = PluginRecord(collection, recordId, payload, 0L, 0L)
            records[collection to recordId] = record
            return record
        }

        override fun update(collection: String, id: String, payload: String): Boolean {
            val key = collection to id
            val existing = records[key] ?: return false
            records[key] = existing.copy(payload = payload)
            return true
        }

        override fun delete(collection: String, id: String): Boolean =
            records.remove(collection to id) != null

        override fun get(collection: String, id: String): PluginRecord? =
            records[collection to id]

        override fun list(collection: String, limit: Int, offset: Int): List<PluginRecord> =
            records.values.filter { it.collection == collection }.drop(offset).take(limit)

        override fun count(collection: String): Int =
            records.values.count { it.collection == collection }

        override fun collections(): List<String> =
            records.values.map { it.collection }.distinct().sorted()

        override fun clear() {
            records.clear()
        }
    }
}
