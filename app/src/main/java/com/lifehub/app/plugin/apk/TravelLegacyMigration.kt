package com.lifehub.app.plugin.apk

import com.lifehub.app.plugin.runtime.readAllRecords
import com.lifehub.pluginapi.PluginDataMigration
import com.lifehub.pluginapi.PluginStorage
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 旅迹旧数据的 schema 迁移，从插件模块复制而来。
 *
 * 宿主不再依赖旅迹模块后，仍需在导出旧库前把 v1/v2 数据迁移到 v3；
 * 该对象只负责数据转换，不包含页面或地图资产。
 */
object TravelLegacyMigration : PluginDataMigration {

    private const val PLACES_COLLECTION = "travel_places"
    private const val RATINGS_COLLECTION = "travel_ratings"
    private const val REVIEWS_COLLECTION = "travel_reviews"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override fun migrate(storage: PluginStorage, fromVersion: Int, toVersion: Int) {
        val now = System.currentTimeMillis()
        if (fromVersion < 2 && toVersion >= 2) {
            storage.readAllRecords(PLACES_COLLECTION).forEach { record ->
                val legacy = runCatching {
                    json.decodeFromString<LegacyTravelPlace>(record.payload)
                }.getOrNull() ?: return@forEach
                if (legacy.note.isBlank()) return@forEach
                val commentId = "legacy-${legacy.id}"
                if (storage.get(REVIEWS_COLLECTION, commentId) != null) return@forEach
                val comment = TravelReview(
                    id = commentId,
                    regionId = legacy.id,
                    regionName = legacy.name,
                    level = legacy.level,
                    cityId = legacy.cityId,
                    cityName = legacy.cityName,
                    provinceId = legacy.provinceId,
                    provinceName = legacy.provinceName,
                    text = legacy.note,
                    createdAt = legacy.updatedAt.takeIf { it > 0L } ?: now,
                    updatedAt = legacy.updatedAt.takeIf { it > 0L } ?: now,
                )
                storage.insert(REVIEWS_COLLECTION, json.encodeToString(comment), commentId)
            }
        }
        if (fromVersion < 3 && toVersion >= 3) {
            val scoresByRegion = mutableMapOf<String, MutableList<Int>>()
            storage.readAllRecords(REVIEWS_COLLECTION).forEach { record ->
                val legacy = runCatching {
                    json.decodeFromString<LegacyTravelReview>(record.payload)
                }.getOrNull() ?: return@forEach
                if (legacy.score in 1..5) {
                    scoresByRegion.getOrPut(legacy.regionId) { mutableListOf() }.add(legacy.score)
                }
                val comment = TravelReview(
                    id = legacy.id,
                    regionId = legacy.regionId,
                    regionName = legacy.regionName,
                    level = legacy.level,
                    cityId = legacy.cityId,
                    cityName = legacy.cityName,
                    provinceId = legacy.provinceId,
                    provinceName = legacy.provinceName,
                    text = legacy.text,
                    createdAt = legacy.createdAt,
                    updatedAt = legacy.updatedAt,
                )
                storage.update(REVIEWS_COLLECTION, record.id, json.encodeToString(comment))
            }
            scoresByRegion.forEach { (regionId, scores) ->
                if (storage.get(RATINGS_COLLECTION, regionId) != null) return@forEach
                val rating = TravelRating(
                    regionId = regionId,
                    rating = scores.average().roundToInt().coerceIn(1, 5),
                    updatedAt = now,
                )
                storage.insert(RATINGS_COLLECTION, json.encodeToString(rating), regionId)
            }
        }
    }

    @Serializable
    private data class LegacyTravelPlace(
        val id: String,
        val name: String,
        val level: String = "county",
        val cityId: String = "",
        val cityName: String = "",
        val provinceId: String = "",
        val provinceName: String = "",
        val note: String = "",
        val lit: Boolean = true,
        val visitedAt: Long = 0L,
        val updatedAt: Long = 0L,
    )

    @Serializable
    private data class LegacyTravelReview(
        val id: String,
        val regionId: String,
        val regionName: String,
        val level: String = "county",
        val cityId: String = "",
        val cityName: String = "",
        val provinceId: String = "",
        val provinceName: String = "",
        val score: Int = 0,
        val text: String = "",
        val createdAt: Long = 0L,
        val updatedAt: Long = 0L,
    )

    @Serializable
    private data class TravelRating(
        val regionId: String,
        val rating: Int,
        val updatedAt: Long = 0L,
    )

    @Serializable
    private data class TravelReview(
        val id: String,
        val regionId: String,
        val regionName: String,
        val level: String = "county",
        val cityId: String = "",
        val cityName: String = "",
        val provinceId: String = "",
        val provinceName: String = "",
        val text: String = "",
        val createdAt: Long = 0L,
        val updatedAt: Long = 0L,
    )
}
