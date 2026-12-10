package com.lifehub.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiSettingsStoreTest {

    private class FakePreferences(
        initial: Map<String, String> = emptyMap(),
    ) : AiPreferences {
        private val strings = initial.toMutableMap()
        private val booleans = mutableMapOf<String, Boolean>()

        override fun getString(key: String): String? = strings[key]

        override fun putString(key: String, value: String?) {
            if (value == null) strings.remove(key) else strings[key] = value
        }

        override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
            booleans[key] ?: defaultValue

        override fun putBoolean(key: String, value: Boolean) {
            booleans[key] = value
        }
    }

    private fun profile(
        id: String,
        name: String = "服务 $id",
        baseUrl: String = "https://api.example.com/v1",
        model: String = "model-$id",
        wireFormat: AiWireFormat = AiWireFormat.OPENAI_CHAT,
    ) = AiProviderProfile(
        id = id,
        name = name,
        baseUrl = baseUrl,
        model = model,
        wireFormat = wireFormat,
    )

    @Test
    fun migratesLegacySingleConfigToDefaultProfile() {
        val store = AiSettingsStore(
            preferences = FakePreferences(
                mapOf(
                    "ai_base_url" to "https://api.deepseek.com/v1",
                    "ai_model" to "deepseek-chat",
                ),
            ),
        )

        val migrated = store.profiles.value.single()
        assertEquals(AI_LEGACY_PROFILE_ID, migrated.id)
        assertEquals("DeepSeek", migrated.name)
        assertEquals("deepseek-chat", migrated.model)
        assertEquals(AiWireFormat.OPENAI_CHAT, migrated.wireFormat)
        assertEquals(AiProviders.DEEPSEEK_ID, migrated.presetId)
        assertEquals(AI_LEGACY_PROFILE_ID, store.activeProfileId.value)
        assertTrue(store.current().isConfigured)
    }

    @Test
    fun startsEmptyWithoutLegacyConfig() {
        val store = AiSettingsStore(FakePreferences())

        assertTrue(store.profiles.value.isEmpty())
        assertEquals("", store.activeProfileId.value)
        assertFalse(store.current().isConfigured)
    }

    @Test
    fun savesProfilesAndSwitchesActiveOne() {
        val store = AiSettingsStore(FakePreferences())

        assertNull(store.saveProfile(profile("pa", baseUrl = "https://api.example.com/v1")))
        assertNull(store.saveProfile(profile("pb", baseUrl = "https://api.other.com/v1")))
        assertEquals("pa", store.activeProfileId.value)

        assertNull(store.setActiveProfile("pb"))
        assertEquals("pb", store.current().profileId)
        assertEquals("model-pb", store.current().model)
        assertNotNull(store.setActiveProfile("missing"))
    }

    @Test
    fun rejectsInvalidProfiles() {
        val store = AiSettingsStore(FakePreferences())

        assertNotNull(store.saveProfile(profile("pa", name = " ")))
        assertNotNull(store.saveProfile(profile("pa", model = "")))
        assertNotNull(store.saveProfile(profile("pa", model = "../etc/passwd")))
        assertNotNull(
            store.saveProfile(profile("pa", baseUrl = "http://api.example.com/v1")),
        )
        assertTrue(store.profiles.value.isEmpty())
    }

    @Test
    fun rejectsGeminiModelWithPathCharacters() {
        val store = AiSettingsStore(FakePreferences())

        val error = store.saveProfile(
            profile(
                id = "gemini",
                baseUrl = "https://generativelanguage.googleapis.com/v1beta",
                model = "models/../secret",
                wireFormat = AiWireFormat.GEMINI,
            ),
        )

        assertNotNull(error)
        assertTrue(store.profiles.value.isEmpty())
    }

    @Test
    fun refusesDeletingActiveProfileWhenAlternativesExist() {
        val store = AiSettingsStore(FakePreferences())
        store.saveProfile(profile("pa"))
        store.saveProfile(profile("pb", baseUrl = "https://api.other.com/v1"))

        assertNotNull(store.deleteProfile("pa"))
        assertEquals(2, store.profiles.value.size)

        assertNull(store.setActiveProfile("pb"))
        assertNull(store.deleteProfile("pa"))
        assertEquals(listOf("pb"), store.profiles.value.map { it.id })
    }

    @Test
    fun allowsDeletingTheOnlyProfile() {
        val store = AiSettingsStore(FakePreferences())
        store.saveProfile(profile("pa"))

        assertNull(store.deleteProfile("pa"))
        assertTrue(store.profiles.value.isEmpty())
        assertEquals("", store.activeProfileId.value)
        assertFalse(store.current().isConfigured)
    }

    @Test
    fun cachesRefreshedModelsOnProfile() {
        val store = AiSettingsStore(FakePreferences())
        store.saveProfile(profile("pa"))

        store.cacheModels("pa", listOf("m2", "m1", "m1", " "))
        store.cacheModels("missing", listOf("x"))

        assertEquals(listOf("m2", "m1"), store.profile("pa")?.models)
    }

    @Test
    fun keepsEnabledFlagAcrossProfileChanges() {
        val store = AiSettingsStore(FakePreferences())
        store.setEnabled(true)
        store.saveProfile(profile("pa"))

        assertTrue(store.current().enabled)
    }

    @Test
    fun limitsProfileCount() {
        val store = AiSettingsStore(FakePreferences())
        repeat(AiProfileRules.MAX_PROFILES) { index ->
            assertNull(store.saveProfile(profile("p$index")))
        }

        assertNotNull(store.saveProfile(profile("overflow")))
        assertEquals(AiProfileRules.MAX_PROFILES, store.profiles.value.size)
    }

    @Test
    fun reloadsPersistedProfiles() {
        val preferences = FakePreferences()
        val store = AiSettingsStore(preferences)
        store.saveProfile(profile("pa"))
        store.setActiveProfile("pa")
        store.cacheModels("pa", listOf("m1"))

        val reloaded = AiSettingsStore(preferences)

        assertEquals(listOf("pa"), reloaded.profiles.value.map { it.id })
        assertEquals("pa", reloaded.activeProfileId.value)
        assertEquals(listOf("m1"), reloaded.profile("pa")?.models)
    }
}
