package com.lifehub.app.plugin.apk

import com.lifehub.app.FakePluginStorage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TravelLegacyMigrationTest {

    @Test
    fun `v1 备注迁移为评论`() {
        val storage = FakePluginStorage().apply {
            insert(
                "travel_places",
                """{"id":"110000","name":"北京市","note":"第一次去北京","updatedAt":10}""",
                "110000",
            )
        }

        TravelLegacyMigration.migrate(storage, fromVersion = 1, toVersion = 3)

        val review = storage.get("travel_reviews", "legacy-110000")
        assertNotNull(review)
        assertEquals(true, review!!.payload.contains("第一次去北京"))
    }

    @Test
    fun `v2 随评评分迁移为地区评分`() {
        val storage = FakePluginStorage().apply {
            insert(
                "travel_reviews",
                """{"id":"r1","regionId":"110000","regionName":"北京市","score":4,"text":"不错"}""",
                "r1",
            )
        }

        TravelLegacyMigration.migrate(storage, fromVersion = 2, toVersion = 3)

        val rating = storage.get("travel_ratings", "110000")
        assertNotNull(rating)
        assertEquals(true, rating!!.payload.contains("\"rating\":4"))
        val review = storage.get("travel_reviews", "r1")
        assertNotNull(review)
        assertEquals(false, review!!.payload.contains("\"score\""))
    }

    @Test
    fun `已存在评分时不覆盖`() {
        val storage = FakePluginStorage().apply {
            insert(
                "travel_reviews",
                """{"id":"r1","regionId":"110000","regionName":"北京市","score":4,"text":"不错"}""",
                "r1",
            )
            insert("travel_ratings", """{"regionId":"110000","rating":2}""", "110000")
        }

        TravelLegacyMigration.migrate(storage, fromVersion = 2, toVersion = 3)

        val rating = storage.get("travel_ratings", "110000")
        assertNotNull(rating)
        assertEquals(true, rating!!.payload.contains("\"rating\":2"))
        assertNull(storage.get("travel_ratings", "missing"))
    }
}
