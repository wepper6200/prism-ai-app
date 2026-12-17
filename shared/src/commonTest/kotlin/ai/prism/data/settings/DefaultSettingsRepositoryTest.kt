package ai.prism.data.settings

import ai.prism.domain.model.AppSettings
import ai.prism.domain.model.DarkMode
import ai.prism.domain.model.TextEncoderMode

import ai.prism.domain.model.ThinkingLevel
import kotlin.test.Test
import kotlin.test.assertEquals

class MapKeyValueStore : KeyValueStore {
    val values = mutableMapOf<String, String>()

    override fun getString(key: String): String? = values[key]

    override fun putString(key: String, value: String) {
        values[key] = value
    }
}

class DefaultSettingsRepositoryTest {

    @Test
    fun musicDurationSurvivesRestartAndIsBounded() {
        val store = MapKeyValueStore()
        val settings = DefaultSettingsRepository(store)
        settings.setMusicSeconds(90)
        assertEquals(90, DefaultSettingsRepository(store).settings.value.musicSeconds)
        settings.setMusicSeconds(600)
        assertEquals(600, DefaultSettingsRepository(store).settings.value.musicSeconds)
        settings.setMusicSeconds(601)
        assertEquals(600, settings.settings.value.musicSeconds)
        settings.setMusicSeconds(0)
        assertEquals(10, settings.settings.value.musicSeconds)
    }

    @Test
    fun parallelReplyLimitPersistsAndIsBounded() {
        val store = MapKeyValueStore()
        val settings = DefaultSettingsRepository(store)
        assertEquals(1, settings.settings.value.maxParallelReplies)
        settings.setMaxParallelReplies(3)
        assertEquals(3, DefaultSettingsRepository(store).settings.value.maxParallelReplies)
        settings.setMaxParallelReplies(20)
        assertEquals(4, settings.settings.value.maxParallelReplies)
        settings.setMaxParallelReplies(0)
        assertEquals(1, settings.settings.value.maxParallelReplies)
    }

    @Test
    fun emptyStoreGivesDefaults() {
        val repository = DefaultSettingsRepository(MapKeyValueStore())
        assertEquals(AppSettings(), repository.settings.value)
    }

    @Test
    fun settingsSurviveRestart() {
        val store = MapKeyValueStore()
        DefaultSettingsRepository(store).apply {

            setDarkMode(DarkMode.DARK)
            setSafeMode(true)
            setTextEncoderMode(TextEncoderMode.Q4)
            setContextLength(32_768)
            setAgentSteps(0)
            setFolderDepth(20)
            setThinkingLevel(ThinkingLevel.HIGH)
            setComputerEnabled(true)
        }

        val restarted = DefaultSettingsRepository(store)

        assertEquals(
            AppSettings(

                darkMode = DarkMode.DARK,
                safeMode = true,
                textEncoderMode = TextEncoderMode.Q4,
                contextLength = 32_768,
                agentSteps = 0,
                folderDepth = 20,
                thinkingLevel = ThinkingLevel.HIGH,
                computerEnabled = true,
            ),
            restarted.settings.value,
        )
    }

    @Test
    fun retiredThemesKeepBrightnessPreference() {
        for (oldStyle in listOf("EXPRESSIVE", "LIQUID_GLASS", "PULSE", "CONTOUR")) {
            val store = MapKeyValueStore().apply {
                values["theme_style"] = oldStyle
                values["dark_mode"] = "DARK"
                values["safe_mode"] = "true"
            }
            val settings = DefaultSettingsRepository(store).settings.value

            assertEquals(DarkMode.DARK, settings.darkMode)
            assertEquals(true, settings.safeMode)
        }
    }

    @Test
    fun corruptedValuesFallBackToDefaults() {
        val store = MapKeyValueStore().apply {
            values["theme_style"] = "NEON"
            values["dark_mode"] = ""
            values["dynamic_color"] = "maybe"
            values["text_encoder_mode"] = "Q2"
        }
        assertEquals(AppSettings(), DefaultSettingsRepository(store).settings.value)
    }
}
