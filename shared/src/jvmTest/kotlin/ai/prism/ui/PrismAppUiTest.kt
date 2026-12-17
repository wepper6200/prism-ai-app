package ai.prism.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.MotionDurationScale
import ai.prism.domain.model.ThinkingLevel
import ai.prism.domain.model.DarkMode
import ai.prism.domain.model.ModelEntry
import ai.prism.domain.model.ModelKind
import ai.prism.domain.model.ModelStatus

import ai.prism.domain.model.VideoModelSettings
import ai.prism.domain.documents.DocumentStatus
import ai.prism.presentation.chat.ChatIntent
import ai.prism.presentation.chat.PickedDocument
import ai.prism.presentation.root.DefaultRootComponent
import ai.prism.presentation.root.RootComponent
import ai.prism.testing.FakeAppUpdater
import ai.prism.testing.FakeModelRepository
import ai.prism.testing.TestApp
import ai.prism.testing.testEmbeddingModel
import ai.prism.testing.testImageModel
import ai.prism.testing.testModel
import ai.prism.testing.testRecognizer
import ai.prism.testing.testVoice
import ai.prism.testing.testVision
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.arkivanov.decompose.DecomposeSettings
import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.decompose.ExperimentalDecomposeApi
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.resume
import kotlinx.coroutines.Dispatchers
import java.awt.Color
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * Сквозной UI-тест: диалог с (подставной) моделью, экран моделей, навигация и темы
 * в широком (Windows) и узком (телефон) макетах. Скриншоты — в `shared/build/screenshots`.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalDecomposeApi::class)
class PrismAppUiTest {

    private val screenshotDir = File(System.getProperty("prism.screenshotDir") ?: "build/screenshots").apply { mkdirs() }

    /**
     * Каталог для скриншота экрана моделей: скачанная модель со зрением, модель без скачанного модуля зрения,
     * скачивающаяся и слишком тяжёлая модели.
     */
    private val models = FakeModelRepository(
        entries = listOf(
            ModelEntry(testModel(vision = testVision()), ModelStatus.Downloaded, fitsInMemory = true),
            ModelEntry(
                testModel(id = "gemma-4-e2b-old", name = "Gemma 4 E2B (без зрения)", vision = testVision("gemma-4-e2b-old")),
                ModelStatus.Paused(downloadedBytes = 2_841_481_184, totalBytes = 3_398_849_280, error = null),
                fitsInMemory = true,
                chatReady = true,
            ),
            ModelEntry(
                testModel(id = "gemma-4-e4b", name = "Gemma 4 E4B", minRamMb = 8192, recommendedFor = listOf("desktop")),
                ModelStatus.Downloading(downloadedBytes = 1_900_000_000, totalBytes = 4_590_807_392),
                fitsInMemory = true,
            ),
            ModelEntry(
                testModel(id = "gemma-4-26b", name = "Gemma 4 26B A4B", minRamMb = 24576, recommendedFor = emptyList()),
                ModelStatus.NotDownloaded,
                fitsInMemory = false,
            ),
            ModelEntry(testImageModel(), ModelStatus.Downloaded, fitsInMemory = true),
            ModelEntry(testEmbeddingModel(), ModelStatus.Downloaded, fitsInMemory = true),
            ModelEntry(
                testImageModel(id = "wan-test", name = "Wan 2.2 TI2V 5B").copy(
                    kind = ModelKind.VIDEO,
                    image = null,
                    video = VideoModelSettings(width = 64, height = 32, frames = 3, fps = 16, steps = 2, imageToVideo = true),
                ),
                ModelStatus.Downloaded,
                fitsInMemory = true,
            ),
        ),
    )

    private fun createApp(app: TestApp = TestApp(models = models)): Pair<TestApp, RootComponent> {
        // Compose UI-тест выполняется вне потока Swing, поэтому проверку главного потока Decompose отключаем.
        DecomposeSettings.update { it.copy(mainThreadCheckEnabled = false) }
        val lifecycle = LifecycleRegistry()
        val root = DefaultRootComponent(DefaultComponentContext(lifecycle = lifecycle), app.dependencies, Dispatchers.Unconfined)
        lifecycle.resume()
        return app to root
    }

    /** «Фотография» для вложения: закат с солнцем. */
    private fun photo(): ByteArray {
        val image = BufferedImage(640, 480, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.paint = GradientPaint(0f, 0f, Color(0x1E3A8A), 0f, 480f, Color(0xF97316))
        g.fillRect(0, 0, 640, 480)
        g.color = Color(0xFDE68A)
        g.fillOval(250, 230, 140, 140)
        g.color = Color(0x0F172A)
        g.fillRect(0, 380, 640, 100)
        g.dispose()
        return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }

    /** Скриншот всего окна или одного узла [tag] (диалоги — отдельный корень сцены). */
    private fun ComposeUiTest.screenshot(name: String, tag: String? = null) {
        waitForIdle()
        val node = if (tag == null) onRoot() else onNodeWithTag(tag)
        val image = node.captureToImage().toAwtImage()
        ImageIO.write(image, "png", File(screenshotDir, "$name.png"))
    }

    private fun ComposeUiTest.sendMessage(text: String) {
        onNodeWithTag("message_input").performTextInput(text)
        onNodeWithTag("send_button").performClick()
        waitForIdle()
    }

    @Test
    fun projectPlanVerificationAndUndoAreVisibleAndRestoreTheFile() = runDesktopComposeUiTest(width = 1100, height = 820) {
        val app = TestApp(models = models)

        app.settings.setAutoApplyEdits(true)
        val folder = Files.createTempDirectory("prism-ui-undo").toFile()
        val file = folder.resolve("main.py").apply { writeText("print(1)") }
        app.engine.queuedReplies += listOf("<tool name=\"read_file\"><path>main.py</path></tool>")
        app.engine.queuedReplies += listOf("<tool name=\"edit_file\"><path>main.py</path><old>print(1)</old><new>print(2)</new></tool>")
        app.engine.queuedReplies += listOf("Готово.")
        val (_, root) = createApp(app)
        setContent { PrismApp(root) }
        onNodeWithTag("new_chat").performClick()
        val chat = assertIs<RootComponent.Child.Chat>(root.stack.value.active.instance).component
        chat.onIntent(ChatIntent.ChooseWorkspace(folder.path))
        sendMessage("Измени main.py")
        onNodeWithTag("project_plan").performScrollTo().assertIsDisplayed()
        assertEquals("print(2)", file.readText())
        screenshot("wide_8_project_plan")
        onNodeWithTag("project_undo").performScrollTo().performClick()
        onNodeWithTag("project_undo_confirm").performClick()
        waitForIdle()
        assertEquals("print(1)", file.readText())
        onNodeWithTag("workbench_notice").assertIsDisplayed()
        screenshot("wide_9_project_undo", "chat_screen")
    }

    @Test
    fun profilesBenchmarksAndBranchingAreReachableOnPhone() = runDesktopComposeUiTest(width = 375, height = 812) {
        val (app, root) = createApp()
        setContent { PrismApp(root) }
        onNodeWithTag("new_chat").performClick()
        onNodeWithTag("quick_model_picker").performClick()
        onNodeWithTag("workbench_open").performClick()
        onNodeWithTag("profile_CODING").performClick()
        assertEquals(ai.prism.domain.model.GenerationProfile.CODING, app.settings.settings.value.generationProfile)
        onNodeWithTag("benchmark_test-model").performScrollTo().performClick()
        waitForIdle()
        assertTrue(app.generation.workbench.value.benchmarks.isNotEmpty())
        screenshot("compact_31_workbench", "workbench_panel")
        onNodeWithTag("benchmark_apply").performScrollTo().performClick()
        sendMessage("Привет")
        onNodeWithText("Привет! Я Prism AI.").performClick()
        onNodeWithTag("message_menu_branch").performClick()
        onNodeWithTag("message_branch_confirm").performClick()
        waitForIdle()
        val current = assertIs<RootComponent.Child.Chat>(root.stack.value.active.instance).component
        assertEquals(2, current.state.value.messages.size)
        screenshot("compact_32_branch", "chat_screen")
    }

    @Test
    fun musicStudioPreservesRussianLyricsAndUsesWideFields() = runDesktopComposeUiTest(width = 375, height = 812) {
        val draft = ai.prism.domain.music.MusicStudioDraft(style = "Фортепиано", language = "ru", lyrics = "[Verse]\nЭто мой текст песни")
        var selected by androidx.compose.runtime.mutableStateOf(draft)
        setContent { ai.prism.ui.theme.PrismTheme(ai.prism.domain.model.AppSettings()) { ai.prism.ui.components.MusicStudio(selected, true) { selected = it } } }
        onNodeWithTag("music_studio_open").performClick()
        onNodeWithTag("music_studio_lyrics").performScrollTo().performTextReplacement("[Verse]\nНовый русский текст")
        assertEquals("[Verse]\nНовый русский текст", selected.lyrics)
        screenshot("compact_33_music_studio", "music_studio_panel")
    }

    @Test
    fun compactNavigationSearchAndPromptSuggestionsWork() = runDesktopComposeUiTest(width = 412, height = 892) {
        val (_, root) = createApp()
        setContent { PrismApp(root) }
        onNodeWithTag("nav_models").performClick()
        onNodeWithTag("models_search").performTextInput("модель которой нет")
        onNodeWithTag("models_no_results").performScrollTo().assertIsDisplayed()
        onNodeWithTag("models_search").performTextReplacement("Gemma")
        onNodeWithTag("models_category_2").performClick()
        onNodeWithTag("models_no_results").performScrollTo().assertIsDisplayed()
        onNodeWithTag("nav_chats").performClick()
        onNodeWithTag("new_chat").performClick()
        onNodeWithTag("chat_suggestion_0").performClick()
        val chat = assertIs<RootComponent.Child.Chat>(root.stack.value.active.instance).component
        assertTrue(chat.state.value.draft.startsWith("Объясни"))
        assertTrue(chat.state.value.messages.isEmpty())
        onNodeWithTag("nav_chats").assertDoesNotExist()
        onNodeWithTag("prompt_category_1").performClick()
        waitForIdle()
        onNodeWithTag("chat_suggestion_1").performScrollTo().performClick()
        assertTrue(chat.state.value.draft.startsWith("Помоги улучшить"))
        assertTrue(chat.state.value.messages.isEmpty())
        screenshot("compact_21_prompt_suggestions")
    }

    @Test
    fun promptCategoryWorksWithAnimationsDisabled() = runDesktopComposeUiTest(
        width = 375,
        height = 812,
        effectContext = object : MotionDurationScale { override val scaleFactor = 0f },
    ) {
        val (_, root) = createApp()
        setContent { PrismApp(root) }
        onNodeWithTag("new_chat").performClick()
        onNodeWithTag("prompt_category_1").performClick()
        onNodeWithTag("chat_suggestion_1").performScrollTo().performClick()
        val chat = assertIs<RootComponent.Child.Chat>(root.stack.value.active.instance).component
        assertTrue(chat.state.value.draft.startsWith("Помоги улучшить"))
        assertTrue(chat.state.value.messages.isEmpty())
    }

    @Test
    fun suggestionsRemainUsableOnSmallPhoneWithLargeText() = checkSuggestionLayout(375, 812, 2f)

    @Test
    fun suggestionsRemainUsableInLandscape() = checkSuggestionLayout(812, 375, 1f)

    private fun checkSuggestionLayout(width: Int, height: Int, fontScale: Float) =
        runDesktopComposeUiTest(width = width, height = height) {
            val (_, root) = createApp()
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) { PrismApp(root) }
            }
            onNodeWithTag("new_chat").performClick()
            onNodeWithTag("chat_suggestion_1").performScrollTo().assertIsDisplayed().performClick()
            val chat = assertIs<RootComponent.Child.Chat>(root.stack.value.active.instance).component
            assertTrue(chat.state.value.draft.startsWith("Помоги сравнить"))
            assertTrue(chat.state.value.messages.isEmpty())
            screenshot("suggestions_" + width + "x" + height + "_font" + fontScale)
        }

    @Test
    fun jumpToLatestReturnsToTheEndOfLongHistory() = runDesktopComposeUiTest(width = 412, height = 892) {
        val (app, root) = createApp()
        setContent { PrismApp(root) }
        onNodeWithTag("new_chat").performClick()
        repeat(8) { index ->
            app.engine.reply = listOf("Ответ $index: " + "Подробное объяснение. ".repeat(12))
            sendMessage("Вопрос $index")
        }
        onNodeWithTag("message_list").performScrollToIndex(0)
        waitForIdle()
        onNode(hasText("Вопрос 0") and hasAnyAncestor(hasTestTag("message_list"))).assertIsDisplayed()
        onNodeWithTag("jump_latest").assertIsDisplayed().performClick()
        waitForIdle()
        onNodeWithText("Ответ 7: ", substring = true).assertIsDisplayed()
        onNode(hasText("Вопрос 0") and hasAnyAncestor(hasTestTag("message_list"))).assertDoesNotExist()
        screenshot("compact_24_jump_latest")
    }

    @Test
    fun chatSearchFiltersAndClearRestoresHistory() = runDesktopComposeUiTest(width = 412, height = 892) {
        val (_, root) = createApp()
        setContent { PrismApp(root) }
        onNodeWithTag("new_chat").performClick()
        sendMessage("Отпуск на море")
        onNodeWithTag("back").performClick()
        val first = root.chatList.state.value.chats.single().id
        onNodeWithTag("new_chat").performClick()
        sendMessage("Рабочие заметки")
        onNodeWithTag("back").performClick()
        val second = root.chatList.state.value.chats.first { it.id != first }.id
        onNodeWithTag("toggle_chat_search").performClick()
        onNodeWithTag("chat_search").performTextInput("ОТПУСК")
        onNodeWithTag("chat_item_$first").assertIsDisplayed()
        onNodeWithTag("chat_item_$second").assertDoesNotExist()
        onNodeWithTag("chat_search").performTextReplacement("несуществующий запрос")
        onNodeWithText("Диалоги не найдены").assertIsDisplayed()
        screenshot("compact_22_chat_search_empty")
        onNodeWithTag("clear_chat_search").performClick()
        onNodeWithTag("chat_item_$first").assertIsDisplayed()
        onNodeWithTag("chat_item_$second").assertIsDisplayed()
        screenshot("compact_23_chat_search_restored")
    }

    @Test
    fun wideLayoutChatsWithModelAndSwitchesAppearance() = runDesktopComposeUiTest(width = 1280, height = 800) {
        val (app, root) = createApp()
        app.settings.setDarkMode(DarkMode.LIGHT)
        setContent { PrismApp(root) }

        onNodeWithTag("welcome").assertIsDisplayed()
        screenshot("wide_1_prism_light_welcome")

        onNodeWithTag("new_chat").performClick()
        onNodeWithTag("chat_screen").assertIsDisplayed()
        sendMessage("Привет! Кто ты?")
        onNodeWithText("Привет! Я Prism AI.", substring = true).assertIsDisplayed()
        assertEquals("Привет! Кто ты?", root.chatList.state.value.chats.single().title)
        screenshot("wide_2_prism_light_chat")

        onNodeWithTag("nav_models").performClick()
        onNodeWithTag("models_screen").assertIsDisplayed()
        screenshot("wide_3_prism_light_models")

        onNodeWithTag("nav_settings").performClick()

        onNodeWithTag("dark_mode_DARK").performClick()
        assertEquals(DarkMode.DARK, app.settings.settings.value.darkMode)
        screenshot("wide_4_prism_dark_settings")

        val chatId = root.chatList.state.value.chats.single().id
        onNodeWithTag("chat_item_$chatId").performClick()
        onNodeWithTag("chat_screen").assertIsDisplayed()
        screenshot("wide_5_prism_dark_chat")

        onNodeWithTag("nav_models").performClick()
        screenshot("wide_6_prism_dark_models")
        app.settings.setDarkMode(DarkMode.LIGHT)
        screenshot("wide_7_prism_light_models")
        onNodeWithTag("new_chat").performClick()
        screenshot("wide_8_prism_light_suggestions")
        app.settings.setDarkMode(DarkMode.DARK)
        screenshot("wide_9_prism_dark_suggestions")
    }

    @Test
    fun compactLayoutUsesSeparateScreens() = runDesktopComposeUiTest(width = 412, height = 892) {
        val (app, root) = createApp()
        app.settings.setDarkMode(DarkMode.LIGHT)
        setContent { PrismApp(root) }

        onNodeWithTag("welcome").assertDoesNotExist()
        screenshot("compact_1_prism_light_empty")

        onNodeWithTag("new_chat").performClick()
        onNodeWithTag("chat_screen").assertIsDisplayed()
        screenshot("compact_2_prism_light_new_chat")
        sendMessage("Расскажи о себе")
        onNodeWithText("Привет! Я Prism AI.", substring = true).assertIsDisplayed()
        screenshot("compact_3_prism_light_chat")

        onNodeWithTag("back").performClick()
        val chatId = root.chatList.state.value.chats.single().id
        onNodeWithTag("chat_item_$chatId").assertIsDisplayed()

        onNodeWithTag("nav_models").performClick()
        onNodeWithTag("models_screen").assertIsDisplayed()
        screenshot("compact_4_prism_light_models")
        onNodeWithTag("back").performClick()

        onNodeWithTag("nav_settings").performClick()

        onNodeWithTag("dark_mode_DARK").performClick()

        screenshot("compact_5_prism_dark_settings")

        onNodeWithTag("back").performClick()
        onNodeWithTag("chat_item_$chatId").performClick()
        onNodeWithTag("chat_screen").assertIsDisplayed()
        screenshot("compact_6_prism_dark_chat")
        app.settings.setDarkMode(DarkMode.LIGHT)
        screenshot("compact_22_prism_light_chat")
    }

    @Test
    fun compactChatWithImage() = runDesktopComposeUiTest(width = 412, height = 892) {
        val (_, root) = createApp()
        setContent { PrismApp(root) }

        onNodeWithTag("new_chat").performClick()
        val chat = assertIs<RootComponent.Child.Chat>(root.stack.value.active.instance).component
        chat.onIntent(ChatIntent.AttachImages(listOf(photo())))
        waitForIdle()
        onNodeWithTag("attachment_strip").assertIsDisplayed()
        onNodeWithTag("message_input").performTextInput("Что на фото?")
        screenshot("compact_7_draft_with_image")

        onNodeWithTag("send_button").performClick()
        waitForIdle()
        onNodeWithTag("message_images").assertIsDisplayed()
        onNodeWithText("Привет! Я Prism AI.", substring = true).assertIsDisplayed()
        assertEquals(1, chat.state.value.messages.first().images.size)
        screenshot("compact_8_chat_with_image")
    }

    /** У активной модели не скачан модуль зрения: вместо выбора фото — объяснение и переход к моделям. */
    @Test
    fun visionDialogExplainsMissingModule() = runDesktopComposeUiTest(width = 412, height = 892) {
        val (_, root) = createApp()
        models.setActive("gemma-4-e2b-old")
        setContent { PrismApp(root) }

        onNodeWithTag("new_chat").performClick()
        onNodeWithTag("input_tools").performClick()
        onNodeWithTag("attach_image").performScrollTo().performClick()
        // A real clipboard image adds a gallery/paste menu; preserve the user clipboard.
        if (onAllNodesWithText("Выбрать фото").fetchSemanticsNodes().isNotEmpty()) {
            onNodeWithText("Выбрать фото").performClick()
        }
        onNodeWithTag("vision_dialog").assertIsDisplayed()
        screenshot("compact_9_vision_dialog", tag = "vision_dialog")

        onNodeWithTag("vision_open_models").performClick()
        onNodeWithTag("models_screen").assertIsDisplayed()
        onNodeWithTag("download_vision_gemma-4-e2b-old").performScrollTo().assertIsDisplayed()
    }

    /** Режим «Нарисовать»: описание отправляется модели изображений, ответ — картинка. */
    @Test
    fun compactChatDrawsPicture() = runDesktopComposeUiTest(width = 412, height = 892) {
        val (app, root) = createApp()
        app.imageGenerator.png = photo()
        setContent { PrismApp(root) }

        onNodeWithTag("new_chat").performClick()
        onNodeWithTag("input_tools").performClick()
        onNodeWithTag("draw_toggle").performScrollTo().performClick()
        onNodeWithTag("message_input").performTextInput("a sunset over the sea")
        screenshot("compact_10_draw_mode")
        onNodeWithTag("send_button").performClick()
        waitForIdle()

        onNodeWithTag("generated_image").assertIsDisplayed()
        assertEquals("a sunset over the sea", app.imageGenerator.lastRequest?.prompt)
        screenshot("compact_11_drawn_picture")
    }

    /** Файлы диалога: строка файлов над полем ввода, ответ с источниками. */
    @Test
    fun compactChatWithDocuments() = runDesktopComposeUiTest(width = 412, height = 892) {
        val (_, root) = createApp()
        setContent { PrismApp(root) }

        onNodeWithTag("new_chat").performClick()
        val chat = assertIs<RootComponent.Child.Chat>(root.stack.value.active.instance).component
        chat.onIntent(
            ChatIntent.AttachDocuments(
                listOf(
                    PickedDocument("Правила отпусков.pdf", "Отпуск — 28 дней в году.\n---\nЗаявление — за две недели.".encodeToByteArray()),
                    PickedDocument("скан.jpg", byteArrayOf(1, 2, 3)),
                ),
            ),
        )
        waitForIdle()
        onNodeWithTag("document_strip").assertIsDisplayed()
        assertEquals(
            listOf(DocumentStatus.READY, DocumentStatus.FAILED),
            chat.state.value.documents.map { it.status },
        )
        onNodeWithTag("message_input").performTextInput("Сколько дней отпуска?")
        screenshot("compact_12_documents")

        onNodeWithTag("send_button").performClick()
        waitForIdle()
        onNodeWithTag("message_sources").assertIsDisplayed()
        onNodeWithTag("toggle_sources").performClick()
        onNodeWithText("Правила отпусков.pdf (с. 1, 2)", substring = true).assertIsDisplayed()
        screenshot("compact_13_answer_with_sources")
    }

    /** Ассистент с папкой проекта: правка файла ждёт разрешения, после — шаги под ответом. */
    @Test
    fun compactAgentAsksBeforeEditing() = runDesktopComposeUiTest(width = 412, height = 892) {
        val (app, root) = createApp()
        val folder = Files.createTempDirectory("prism-ui-project").toFile()
        folder.resolve("main.py").writeText("print('old')\n")
        app.engine.queuedReplies += listOf(
            "Поправлю вывод.\n<tool name=\"edit_file\">\n<path>main.py</path>\n<old>print('old')</old>\n<new>print('new')</new>\n</tool>",
        )
        app.engine.queuedReplies += listOf("Готово: программа теперь печатает new.")
        setContent { PrismApp(root) }

        onNodeWithTag("new_chat").performClick()
        val chat = assertIs<RootComponent.Child.Chat>(root.stack.value.active.instance).component
        chat.onIntent(ChatIntent.ChooseWorkspace(folder.path))
        waitForIdle()
        onNodeWithText(folder.name).assertIsDisplayed()
        onNodeWithTag("message_input").performTextInput("Поменяй вывод на new")
        onNodeWithTag("send_button").performClick()
        waitForIdle()

        onNodeWithTag("pending_action").assertIsDisplayed()
        screenshot("compact_14_agent_approval")
        onNodeWithTag("pending_approve").performClick()
        waitForIdle()

        assertEquals("print('new')\n", folder.resolve("main.py").readText())
        onNodeWithTag("agent_steps").assertIsDisplayed()
        screenshot("compact_15_agent_done")
    }

    /** Режим «Видео»: описание уходит модели видео, ответ — проигрываемый ролик. */
    @Test
    fun compactChatMakesVideo() = runDesktopComposeUiTest(width = 412, height = 892) {
        val (app, root) = createApp()
        app.imageGenerator.avi = checkNotNull(javaClass.getResourceAsStream("/three-frames.avi")).readBytes()
        setContent { PrismApp(root) }

        onNodeWithTag("new_chat").performClick()
        onNodeWithTag("input_tools").performClick()
        onNodeWithTag("video_toggle").performScrollTo().performClick()
        onNodeWithTag("message_input").performTextInput("a red sunset over the sea")
        onNodeWithTag("send_button").performClick()
        waitForIdle()

        onNodeWithTag("generated_video").assertIsDisplayed()
        assertEquals(3, app.imageGenerator.lastVideoRequest?.frames)
        screenshot("compact_16_video")
    }

    @Test
    fun windowTaskPickerRoutesApprovalAndReportsResult() = runDesktopComposeUiTest(width = 1024, height = 800) {
        val window = ai.prism.domain.agent.DesktopWindow(24, 7, "1", "Тестовый редактор", "editor")
        var invoked = false
        val control = object : ai.prism.domain.agent.WindowControl {
            override suspend fun windows() = listOf(window)
            override suspend fun inspect(window: ai.prism.domain.agent.DesktopWindow) =
                ai.prism.domain.agent.WindowObservation(window.title, listOf(
                    ai.prism.domain.agent.WindowElement("button-id", "Открыть документ", "Button", listOf("invoke")),
                ))
            override suspend fun act(
                window: ai.prism.domain.agent.DesktopWindow,
                element: ai.prism.domain.agent.WindowElement,
                operation: ai.prism.domain.agent.WindowOperation,
                text: String,
            ) {
                assertEquals("button-id", element.id)
                assertEquals(ai.prism.domain.agent.WindowOperation.INVOKE, operation)
                invoked = true
            }
        }
        val (app, root) = createApp(TestApp(windowControl = control))
        app.engine.queuedReplies += listOf("Уже открыл документ.")
        app.engine.queuedReplies += listOf("<tool name=\"window_control\"><action>invoke</action><element>1</element></tool>")
        app.engine.queuedReplies += listOf("Документ открыт.")
        setContent { PrismApp(root) }
        onNodeWithTag("new_chat").performClick()
        onNodeWithTag("window_control").performClick()
        onNodeWithText("Тестовый редактор").performClick()
        onNodeWithTag("whole_desktop_scope").performClick()
        onNodeWithText("Одно окно").performClick()
        onNodeWithTag("window_task").performTextInput("Открой документ")
        onNodeWithTag("window_automatic").performScrollTo().performClick()
        onNodeWithText("Запустить автоматически").assertExists()
        onNodeWithTag("window_automatic").performClick()
        onNodeWithText("Начать задачу").assertExists()
        screenshot("wide_10_window_task", "window_task_dialog")
        onNodeWithText("Начать задачу").performClick()
        onNodeWithTag("pending_approve").performScrollTo().assertIsDisplayed()
        assertEquals(false, invoked)
        onNodeWithTag("pending_approve").performClick()
        onNodeWithText("Действия, выполненные Prism:", substring = true).assertExists()
        onNodeWithText("Документ открыт.").assertDoesNotExist()
        assertEquals(true, invoked)
    }

    @Test
    fun compactSettingsChangesConcurrentReplyLimit() = runDesktopComposeUiTest(width = 412, height = 892) {
        val (app, root) = createApp(TestApp(models = models))
        setContent { PrismApp(root) }
        onNodeWithTag("nav_settings").performClick()
        onNodeWithTag("parallel_reply_3").performScrollTo().performClick()
        waitForIdle()
        assertEquals(3, app.settings.settings.value.maxParallelReplies)
        screenshot("compact_34_parallel_replies")
    }

    /** Обновление: по кнопке в настройках находится новая версия, затем скачивается и ставится. */
    @Test
    fun compactSettingsInstallsUpdate() = runDesktopComposeUiTest(width = 412, height = 892) {
        val updater = FakeAppUpdater()
        val (_, root) = createApp(TestApp(models = models, updater = updater))
        setContent { PrismApp(root) }

        onNodeWithTag("nav_settings").performClick()
        onNodeWithTag("update_check").performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("Доступна версия 0.9.0").assertExists()
        onNodeWithTag("update_install").performScrollTo()
        screenshot("compact_19_update_available")

        onNodeWithTag("update_install").performClick()
        waitForIdle()
        assertEquals(listOf("/updates/PrismAI-0.9.0-android-arm64.apk"), updater.installed)
    }

    /** Голос: микрофон диктует текст в поле ввода, кнопка под ответом озвучивает его. */
    @Test
    fun compactVoiceDictatesAndSpeaks() = runDesktopComposeUiTest(width = 412, height = 892) {
        DecomposeSettings.update { it.copy(mainThreadCheckEnabled = false) }
        val app = TestApp(
            models = FakeModelRepository(
                entries = listOf(
                    ModelEntry(testModel(), ModelStatus.Downloaded, fitsInMemory = true),
                    ModelEntry(testRecognizer(), ModelStatus.Downloaded, fitsInMemory = true),
                    ModelEntry(testVoice(), ModelStatus.Downloaded, fitsInMemory = true),
                ),
            ),
        )
        val lifecycle = LifecycleRegistry()
        val root = DefaultRootComponent(DefaultComponentContext(lifecycle = lifecycle), app.dependencies, Dispatchers.Unconfined)
        lifecycle.resume()
        setContent { PrismApp(root) }

        onNodeWithTag("new_chat").performClick()
        onNodeWithTag("conversation_button").assertIsDisplayed()
        onNodeWithTag("mic_button").performClick()
        waitForIdle()
        onNodeWithText("Какая сегодня погода?").assertIsDisplayed()
        screenshot("compact_17_dictation")

        onNodeWithTag("send_button").performClick()
        waitForIdle()
        onNodeWithTag("speak_button").performClick()
        waitForIdle()
        assertEquals(listOf("Привет!", "Я Призм эй-ай."), app.speechEngine.spoken)
        screenshot("compact_18_spoken_answer")
    }

    /** Без модели распознавания речи микрофон объясняет, что скачать. */
    @Test
    fun voiceDialogAsksToDownloadRecognizer() = runDesktopComposeUiTest(width = 412, height = 892) {
        DecomposeSettings.update { it.copy(mainThreadCheckEnabled = false) }
        val app = TestApp(
            models = FakeModelRepository(
                entries = listOf(
                    ModelEntry(testModel(), ModelStatus.Downloaded, fitsInMemory = true),
                    ModelEntry(testRecognizer(), ModelStatus.NotDownloaded, fitsInMemory = true),
                    ModelEntry(testVoice(), ModelStatus.NotDownloaded, fitsInMemory = true),
                ),
            ),
        )
        val lifecycle = LifecycleRegistry()
        val root = DefaultRootComponent(DefaultComponentContext(lifecycle = lifecycle), app.dependencies, Dispatchers.Unconfined)
        lifecycle.resume()
        setContent { PrismApp(root) }

        onNodeWithTag("new_chat").performClick()
        onNodeWithTag("mic_button").performClick()
        onNodeWithTag("voice_dialog").assertIsDisplayed()
        screenshot("compact_19_voice_dialog", tag = "voice_dialog")
        assertEquals(0, app.audioInput.started)

        onNodeWithTag("voice_open_models").performClick()
        onNodeWithTag("models_screen").assertIsDisplayed()
    }
    @Test
    fun compactChatCreatesMusic() = runDesktopComposeUiTest(width = 360, height = 800) {
        DecomposeSettings.update { it.copy(mainThreadCheckEnabled = false) }
        val generator = object : ai.prism.domain.music.MusicGenerator {
            override val isSupported = true
            override suspend fun generate(
                files: Map<String, String>,
                request: ai.prism.domain.music.MusicRequest,
                onProgress: (ai.prism.domain.imagegen.ImageGenerationProgress) -> Unit,
            ): ByteArray {
                val bytes = java.nio.ByteBuffer.allocate(60).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                bytes.put("RIFF".toByteArray()).putInt(52).put("WAVEfmt ".toByteArray()).putInt(16)
                bytes.putShort(1).putShort(2).putInt(48000).putInt(192000).putShort(4).putShort(16)
                bytes.put("data".toByteArray()).putInt(16).put(ByteArray(16))
                return bytes.array()
            }
            override fun cancel() = Unit
            override suspend fun release() = Unit
        }
        val app = TestApp(
            engine = ai.prism.testing.FakeInferenceEngine(reply = listOf("""{"caption":"Calm piano instrumental","lyrics":"[Instrumental]"}""")),
            models = FakeModelRepository(listOf(
                ModelEntry(testModel(), ModelStatus.Downloaded, true),
                ModelEntry(testModel().copy(id = "music", name = "Prism Music 1", kind = ModelKind.MUSIC), ModelStatus.Downloaded, true),
            )),
            musicGenerator = generator,
        )
        val lifecycle = LifecycleRegistry()
        val root = DefaultRootComponent(DefaultComponentContext(lifecycle = lifecycle), app.dependencies, Dispatchers.Unconfined)
        lifecycle.resume()
        setContent { PrismApp(root) }
        onNodeWithTag("new_chat").performClick()
        onNodeWithTag("input_tools").performClick()
        onNodeWithTag("music_toggle").performScrollTo().performClick()
        onNodeWithTag("message_input").performTextInput("Calm piano instrumental")
        onNodeWithTag("send_button").performClick()
        waitForIdle()
        onNodeWithTag("generated_music").assertIsDisplayed()
        screenshot("compact_20_music")
    }

    @Test
    fun messageMenuEditsCopyWithoutLosingHistoryAndFormatsReplies() = runDesktopComposeUiTest(width = 412, height = 892) {
        val (app, root) = createApp()
        app.engine.reply = listOf("## План\n**Важный текст**\n\n" + "```kotlin\nval value = 42\n```\n\n| Имя | Значение |\n| --- | --- |\n| Ответ | 42 |")
        setContent { PrismApp(root) }
        onNodeWithTag("new_chat").performClick()
        sendMessage("Первый запрос")
        onNodeWithTag("reply_code", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        onNodeWithTag("reply_table", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        screenshot("compact_25_rich_reply")

        app.settings.setDarkMode(DarkMode.LIGHT)
        screenshot("compact_25_rich_reply_prism_light")
        app.settings.setDarkMode(DarkMode.DARK)
        screenshot("compact_25_rich_reply_prism_dark")
        onNodeWithTag("message_list").performScrollToIndex(0)
        onNodeWithTag("user_message_actions").performClick()
        onNodeWithTag("message_menu_edit").performClick()
        onNodeWithTag("message_edit_input").performTextReplacement("Уточнённый запрос")
        onNodeWithTag("message_edit_apply").performClick()
        val chat = assertIs<RootComponent.Child.Chat>(root.stack.value.active.instance).component
        assertEquals("Уточнённый запрос", chat.state.value.draft)
        assertEquals("Первый запрос", chat.state.value.messages.first().text)
        assertEquals(2, chat.state.value.messages.size)
    }

    @Test
    fun quickPickerAndChatManagementWork() = runDesktopComposeUiTest(width = 412, height = 892) {
        val (_, root) = createApp()
        setContent { PrismApp(root) }
        onNodeWithTag("new_chat").performClick()
        sendMessage("Мои идеи")
        onNodeWithTag("quick_model_picker").performClick()
        onNodeWithTag("quick_model_gemma-4-e2b-old").performClick()
        val chat = assertIs<RootComponent.Child.Chat>(root.stack.value.active.instance).component
        assertEquals("gemma-4-e2b-old", chat.state.value.activeModelId)
        onNodeWithTag("back").performClick()
        onNodeWithTag("chat_menu").performClick()
        onNodeWithTag("chat_rename").performClick()
        onNodeWithTag("chat_rename_input").performTextReplacement("Планы на неделю")
        onNodeWithTag("chat_rename_save").performClick()
        assertEquals("Планы на неделю", root.chatList.state.value.chats.single().title)
        onNodeWithTag("chat_menu").performClick()
        onNodeWithTag("chat_pin").performClick()
        assertTrue(root.chatList.state.value.chats.single().pinned)
        onNodeWithTag("chat_menu").performClick()
        onNodeWithTag("chat_delete").performClick()
        onNodeWithTag("confirm_delete").performClick()
        onNodeWithTag("chat_undo").assertIsDisplayed().performClick()
        assertEquals("Планы на неделю", root.chatList.state.value.chats.single().title)
        screenshot("compact_26_managed_chats")
    }

    @Test
    fun assistantCapabilitiesScrollInBothDirections() = runDesktopComposeUiTest(width = 375, height = 400) {
        setContent {
            ai.prism.ui.components.AgentContextRow(
                workspaceName = null,
                internetEnabled = true,
                onPickWorkspace = {},
                onRemoveWorkspace = {},
                onToggleInternet = {},
                computerEnabled = true,
                thinkingLevel = ThinkingLevel.OFF,
            )
        }

        val left = onNodeWithTag("context_chips_left")
        val right = onNodeWithTag("context_chips_right")
        left.assertIsNotEnabled()
        repeat(3) { right.performClick() }
        right.assertIsNotEnabled()
        onNodeWithTag("thinking_chip").assertIsDisplayed()
        repeat(3) { left.performClick() }
        left.assertIsNotEnabled()
        onNodeWithTag("workspace_chip").assertIsDisplayed()
    }

    @Test
    fun toolsPanelShowsOnlyAvailableModes() = runDesktopComposeUiTest(width = 375, height = 812) {
        val (_, root) = createApp()
        setContent { PrismApp(root) }
        onNodeWithTag("new_chat").performClick()
        onNodeWithTag("input_tools").performClick()
        onNodeWithTag("chat_mode").assertIsDisplayed()
        screenshot("compact_27_tools_panel", tag = "tools_panel")
        onNodeWithTag("draw_toggle").performScrollTo().performClick()
        val chat = assertIs<RootComponent.Child.Chat>(root.stack.value.active.instance).component
        assertTrue(chat.state.value.drawMode)
        onNodeWithTag("input_tools").performClick()
        onNodeWithTag("chat_mode").performClick()
        assertTrue(!chat.state.value.drawMode)
    }

    @Test
    fun audioSeekRestartsPlaybackAtSelectedPosition() = runDesktopComposeUiTest(width = 412, height = 400) {
        val rate = 8000
        val pcm = ByteArray(rate * 2 * 2)
        val wav = java.nio.ByteBuffer.allocate(44 + pcm.size).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVEfmt ".toByteArray()).putInt(16)
            putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
            put("data".toByteArray()).putInt(pcm.size).put(pcm)
        }.array()
        val starts = mutableListOf<Int>()
        var cancellations = 0
        setContent {
            ai.prism.ui.theme.PrismTheme(ai.prism.domain.model.AppSettings()) {
                ai.prism.ui.components.MusicPlayer("test.wav", { wav }, { sound ->
                    starts += sound.sampleCount
                    try { kotlinx.coroutines.awaitCancellation() } finally { cancellations++ }
                })
            }
        }
        waitUntil(timeoutMillis = 5000) { onNodeWithTag("music_duration").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].first().text == "0:02" }
        onNodeWithTag("music_play_pause").performClick()
        waitUntil(timeoutMillis = 5000) { starts.size == 1 }
        onNodeWithTag("music_seek").performSemanticsAction(SemanticsActions.SetProgress) { it(1f) }
        waitUntil(timeoutMillis = 5000) { starts.size >= 2 }
        assertEquals(rate * 2, starts.first())
        assertEquals(rate, starts.last())
        assertTrue(cancellations >= 1)
        onNodeWithTag("music_play_pause").performClick()
        waitUntil(timeoutMillis = 5000) { cancellations >= 2 }
    }

    @Test
    fun restingChatRowsHideDeleteBackgroundAndSwipeStillConfirms() = runDesktopComposeUiTest(width = 412, height = 892) {
        val (_, root) = createApp()
        setContent { PrismApp(root) }
        onNodeWithTag("new_chat").performClick()
        sendMessage("Сохранённый диалог")
        onNodeWithTag("back").performClick()
        val id = root.chatList.state.value.chats.single().id
        onNodeWithContentDescription("Удалить").assertDoesNotExist()
        screenshot("compact_29_chat_list_at_rest")
        onNodeWithTag("chat_item_" + id).performTouchInput { swipeLeft() }
        onNodeWithTag("confirm_delete").assertIsDisplayed()
        onNodeWithText("Отмена").performClick()
        onNodeWithTag("chat_item_" + id).assertIsDisplayed()
        screenshot("compact_30_chat_list_after_cancel", tag = "chat_item_" + id)
        onNodeWithContentDescription("Удалить").assertDoesNotExist()
    }

}
