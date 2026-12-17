package ai.prism.service.agent

import ai.prism.domain.agent.AgentStep
import ai.prism.domain.agent.AgentStepStatus
import ai.prism.domain.agent.AgentTool
import ai.prism.core.currentTimeMillis
import ai.prism.domain.agent.CommandRunner
import ai.prism.domain.agent.Computer
import ai.prism.domain.agent.MouseButton
import ai.prism.domain.agent.ScreenCapture
import ai.prism.domain.agent.ScreenControl
import ai.prism.domain.agent.PendingAction
import ai.prism.domain.agent.RunningTool
import ai.prism.domain.agent.Shell
import ai.prism.domain.agent.WebClient
import ai.prism.domain.agent.WebException
import ai.prism.domain.agent.Workspace
import ai.prism.domain.agent.WorkspaceEntry
import ai.prism.domain.agent.WorkspaceException
import ai.prism.domain.inference.PromptImage
import ai.prism.domain.mcp.McpCallResult
import ai.prism.domain.mcp.McpTool
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import ai.prism.domain.model.AppSettings
import ai.prism.domain.repository.ImageException
import ai.prism.domain.repository.ImageStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.roundToInt

private val fileMutationLock = Mutex()

/**
 * Итог вызова инструмента: текст для модели, шаг для показа пользователю (`null` — вызов не распознан)
 * и изображения для модели (снимок экрана).
 */
data class ToolOutcome(
    val result: String,
    val step: AgentStep?,
    val images: List<PromptImage> = emptyList(),
    val inputPerformed: Boolean = false,
)

/**
 * Инструменты ассистента в одном диалоге: папка проекта [workspace] (если выбрана), интернет [web]
 * (если включён), команды [commands] и компьютер [computer] (Desktop, если включён «Компьютер»: файлы
 * по полному пути, сведения о системе, запуск программ). Изменения файлов в папке проекта и скачивание требуют
 * разрешения [approve], если не включено автоприменение [autoApplyEdits]; команды, программы и любые действия
 * с файлами вне папки проекта — всегда (разрешённое чтение папки действует до конца ответа).
 */
class AgentToolbox(
    private val workspace: Workspace?,
    private val web: WebClient?,
    private val commands: CommandRunner,
    private val autoApplyEdits: Boolean,
    /** На сколько уровней `list_files` раскрывает вложенные папки; 0 — без ограничения (до [MAX_ENTRIES] строк). */
    private val folderDepth: Int = AppSettings.DEFAULT_FOLDER_DEPTH,
    private val computer: Computer? = null,
    /** Управление экраном: только с «Компьютер» и моделью, которая видит изображения; снимки сохраняются в [imageStore]. */
    private val screen: ScreenControl? = null,
    private val imageStore: ImageStore? = null,
    /** Инструменты MCP-серверов пользователя и их вызов. */
    val mcpTools: List<McpTool> = emptyList(),
    private val callMcp: suspend (McpTool, JsonObject) -> McpCallResult = { _, _ -> McpCallResult("error: MCP is not available", true) },
    /** Ход долгой команды: последние строки вывода; `null` — команда закончилась. */
    private val onRunning: (RunningTool?) -> Unit = {},
    private val beforeProjectWrite: suspend (String, ByteArray?, ByteArray) -> Unit = { _, _, _ -> },
    private val approve: suspend (PendingAction) -> Boolean,
    private val newId: () -> String,
    private val window: WindowSession? = null,
) {
    /** Инструменты, доступные в этом диалоге. */
    val tools: List<AgentTool> = if (window != null) {
        listOf(AgentTool.WINDOW_CONTROL) + AgentTool.entries.filter { window.wholeDesktop && screen != null && imageStore != null && it.isScreen }
    } else AgentTool.entries.filter { tool ->
        tool != AgentTool.MCP && tool != AgentTool.WINDOW_CONTROL &&
            (!tool.needsInternet || web != null) &&
            (!tool.needsWorkspace || workspace != null || computer != null) &&
            (!tool.needsComputer || computer != null) &&
            (!tool.isScreen || (screen != null && imageStore != null)) &&
            (tool != AgentTool.RUN_COMMAND || (commands.isSupported && (workspace?.localPath != null || computer != null)))
    }

    /** Папки вне проекта, которые пользователь разрешил читать в этом ответе (полные пути). */
    private val readableFolders = mutableSetOf<String>()

    /** Во сколько раз экран больше последнего снимка, который видела модель (координаты — в пикселях снимка). */
    private var scaleX = 0.0
    private var scaleY = 0.0
    private val desktopCaptures = mutableListOf<String>()
    private var screenPreview: String? = null
    private var screenshotWidth = 0
    private var screenshotHeight = 0

    suspend fun releaseDesktopCaptures() {
        if (desktopCaptures.isNotEmpty()) imageStore?.delete(desktopCaptures.toList())
        desktopCaptures.clear()
    }

    suspend fun execute(call: ToolCall): ToolOutcome {
        mcpTools.firstOrNull { it.callName == call.name }?.let { return mcp(it, call) }
        val tool = AgentTool.byName(call.name)?.takeIf { it in tools }
            ?: return ToolOutcome(
                "error: unknown tool \"${call.name}\". Available: ${(tools.map { it.toolName } + mcpTools.map { it.callName }).joinToString()}",
                null,
            )
        return try {
            if (window?.needsVisualDraftCheck == true && tool.isScreen && tool != AgentTool.SCREENSHOT) {
                throw WorkspaceException("The draft already has keyboard input. Use window_control submit_text for visual confirmation.")
            }
            when (tool) {
                AgentTool.WEB_SEARCH -> webSearch(call.arg("query"))
                AgentTool.FETCH_PAGE -> fetchPage(call.arg("url"))
                AgentTool.DOWNLOAD_FILE -> download(call.arg("url"), call.arg("path"))
                AgentTool.LIST_FILES -> listFiles(call.optional("path") ?: ".")
                AgentTool.READ_FILE -> readFile(
                    path = call.arg("path"),
                    startLine = call.optionalInt("start_line"),
                    endLine = call.optionalInt("end_line"),
                )
                AgentTool.SEARCH_FILES -> searchFiles(call.arg("query"), call.optional("path"))
                AgentTool.WRITE_FILE -> writeFile(
                    path = call.arg("path"),
                    content = call.rawOptional("content", "text", "code").orEmpty(),
                )
                AgentTool.EDIT_FILE -> editFile(
                    path = call.arg("path"),
                    old = call.rawOptional("old", "old_text", "old_string", "old_code", "old_content", "original", "before", "from", "search", "find"),
                    new = call.rawOptional("new", "new_text", "new_string", "new_code", "new_content", "replacement", "after", "to", "replace").orEmpty(),
                    receivedArgs = call.args.keys,
                )
                AgentTool.RUN_COMMAND -> runCommand(
                    command = call.arg("command"),
                    shell = if (call.optional("shell")?.lowercase()?.startsWith("power") == true) Shell.POWERSHELL else Shell.DEFAULT,
                    folder = call.optional("folder"),
                    timeoutSeconds = call.optional("timeout")?.filter { it.isDigit() }?.toLongOrNull(),
                )
                AgentTool.WINDOW_CONTROL -> checkNotNull(window).execute(call, approve, newId, imageStore)
                AgentTool.SYSTEM_INFO -> systemInfo()
                AgentTool.OPEN_PROGRAM -> openProgram(call.arg("target"), call.optional("arguments").orEmpty())
                AgentTool.SCREENSHOT -> screenAction(AgentTool.SCREENSHOT, "") { control -> control.capture() }
                AgentTool.MOVE_POINTER -> {
                    val x = call.number("x")
                    val y = call.number("y")
                    if (window != null) checkScreenshotPoint(x, y)
                    screenAction(AgentTool.MOVE_POINTER, "$x, $y") { control ->
                        val (screenX, screenY) = toScreen(x, y)
                        control.movePointer(screenX, screenY)
                    }
                }
                AgentTool.CLICK -> {
                    val x = call.number("x")
                    val y = call.number("y")
                    val kind = call.optional("button")?.lowercase().orEmpty()
                    val button = when {
                        "right" in kind -> MouseButton.RIGHT
                        "middle" in kind -> MouseButton.MIDDLE
                        else -> MouseButton.LEFT
                    }
                    val double = "double" in kind
                    if (window != null) checkScreenshotPoint(x, y)
                    screenAction(AgentTool.CLICK, "$x, $y" + if (kind.isEmpty()) "" else " ($kind)") { control ->
                        val (screenX, screenY) = toScreen(x, y)
                        control.click(screenX, screenY, button, double)
                    }
                }
                AgentTool.TYPE_TEXT -> {
                    val text = call.args["text"]?.takeIf { it.isNotEmpty() } ?: throw MissingArgument("text")
                    screenAction(AgentTool.TYPE_TEXT, text.take(LINE_CHARS)) { control -> control.type(text) }
                }
                AgentTool.PRESS_KEYS -> {
                    val keys = call.arg("keys")
                    screenAction(AgentTool.PRESS_KEYS, keys) { control -> control.press(keys) }
                }
                AgentTool.SCROLL -> {
                    val x = call.number("x")
                    val y = call.number("y")
                    val amount = call.optional("amount")?.let { value -> value.trim().toIntOrNull() } ?: DEFAULT_SCROLL
                    if (window != null) checkScreenshotPoint(x, y)
                    screenAction(AgentTool.SCROLL, "$x, $y: $amount") { control ->
                        val (screenX, screenY) = toScreen(x, y)
                        control.scroll(screenX, screenY, amount)
                    }
                }
                // Инструменты MCP вызываются по своим именам (выше); «mcp» модели не показывается.
                AgentTool.MCP -> ToolOutcome("error: call an MCP tool by its own name", null)
            }
        } catch (e: MissingArgument) {
            ToolOutcome("error: missing argument <${e.name}>", AgentStep(tool, call.args.values.firstOrNull().orEmpty(), e.message.orEmpty(), AgentStepStatus.FAILED))
        } catch (e: WorkspaceException) {
            failed(tool, call.args["path"] ?: call.args["target"] ?: call.args.values.firstOrNull().orEmpty(), e.message.orEmpty())
        } catch (e: WebException) {
            failed(tool, call.args["url"] ?: call.args["query"].orEmpty(), e.message.orEmpty())
        }
    }

    /**
     * Где лежит [path]: в папке проекта (относительный путь или полный путь внутри неё) или на компьютере
     * (полный путь, если включён «Компьютер»).
     */
    private suspend fun target(path: String): FileTarget {
        val pc = computer
        if (pc != null && pc.isAbsolute(path)) {
            val inside = workspace?.localPath?.let { pc.relativeTo(it, path) }
            if (inside != null) return FileTarget(checkNotNull(workspace), inside, inside, outside = false)
            val located = pc.locate(path) ?: throw WorkspaceException("path not found: $path")
            return FileTarget(located.folder, located.relative, located.display, outside = true)
        }
        val folder = workspace ?: throw WorkspaceException("no project folder is open: use a full path, for example ${pc?.homePath.orEmpty()}")
        return FileTarget(folder, path, path, outside = false)
    }

    private class FileTarget(val folder: Workspace, val path: String, val display: String, val outside: Boolean)

    private suspend fun webSearch(query: String): ToolOutcome {
        val results = checkNotNull(web).search(query)
        val text = if (results.isEmpty()) {
            "no results"
        } else {
            results.withIndex().joinToString("\n\n") { (index, result) -> "${index + 1}. ${result.title}\n${result.url}\n${result.snippet}" }
        }
        return done(AgentTool.WEB_SEARCH, query, text, text)
    }

    private suspend fun fetchPage(url: String): ToolOutcome {
        val text = checkNotNull(web).fetchText(url, PAGE_CHARS)
        return done(AgentTool.FETCH_PAGE, url, text.ifBlank { "the page has no text" }, text.take(DETAIL_CHARS))
    }

    private suspend fun download(url: String, path: String): ToolOutcome {
        val target = target(path)
        if (!confirm(AgentTool.DOWNLOAD_FILE, target, url)) return rejected(AgentTool.DOWNLOAD_FILE, target.display)
        val bytes = checkNotNull(web).download(url, MAX_DOWNLOAD_BYTES)
        target.folder.write(target.path, bytes)
        return done(AgentTool.DOWNLOAD_FILE, target.display, "saved ${target.display} (${bytes.size} bytes)", url)
    }

    /**
     * Файлы и папки вместе с вложенными (до [folderDepth] уровней): модели не нужно открывать каждую папку
     * отдельным шагом. Служебные папки (.git, build…) показываются, но не раскрываются.
     */
    private suspend fun listFiles(path: String): ToolOutcome {
        val target = target(path)
        if (target.outside && !mayRead(target.display, folder = true)) return rejected(AgentTool.LIST_FILES, target.display)
        val folder = target.folder
        val entries = mutableListOf<WorkspaceEntry>()
        var level = folder.list(target.path)
        var depth = 1
        var truncated = false
        while (level.isNotEmpty()) {
            val room = MAX_ENTRIES - entries.size
            if (level.size > room) {
                entries += level.take(room)
                truncated = true
                break
            }
            entries += level
            if (folderDepth > 0 && depth >= folderDepth) {
                truncated = level.any { it.isDirectory && it.path.substringAfterLast('/') !in SKIPPED_FOLDERS }
                break
            }
            level = level
                .filter { it.isDirectory && it.path.substringAfterLast('/') !in SKIPPED_FOLDERS }
                .flatMap { folder.list(it.path) }
            depth++
        }
        val text = if (entries.isEmpty()) {
            "empty folder"
        } else {
            entries.sortedBy { it.path }
                .joinToString("\n") { entry ->
                    val shown = if (target.outside) target.folderPath(entry.path) else entry.path
                    if (entry.isDirectory) "$shown/" else "$shown (${entry.sizeBytes} bytes)"
                } +
                if (truncated) "\n… (more inside; list a subfolder to see it)" else ""
        }
        return done(AgentTool.LIST_FILES, target.display, text, text.take(DETAIL_CHARS))
    }

    private suspend fun readFile(path: String, startLine: Int? = null, endLine: Int? = null): ToolOutcome {
        val target = target(path)
        if (target.outside && !mayRead(target.display, folder = false)) return rejected(AgentTool.READ_FILE, target.display)
        val text = textOf(target.folder.read(target.path))
            ?: return failed(AgentTool.READ_FILE, target.display, "binary file, cannot be read as text")
        val shown = if (startLine != null || endLine != null) {
            val lines = text.lines()
            val totalLines = lines.size
            val from = (startLine ?: 1).coerceIn(1, totalLines.coerceAtLeast(1))
            val to = (endLine ?: totalLines).coerceIn(from, totalLines.coerceAtLeast(1))
            val slice = StringBuilder()
            var lastShown = from - 1
            for (lineIndex in (from - 1) until to) {
                val line = lines[lineIndex]
                val addition = if (slice.isEmpty()) line else "\n$line"
                if (slice.isNotEmpty() && slice.length + addition.length > FILE_CHARS) break
                if (slice.isEmpty() && addition.length > FILE_CHARS) {
                    slice.append(addition.take(FILE_CHARS))
                    lastShown = lineIndex + 1
                    break
                }
                slice.append(addition)
                lastShown = lineIndex + 1
            }
            val suffix = if (lastShown < totalLines) {
                "\n… (lines $from–$lastShown of $totalLines; use read_file with start_line=${lastShown + 1} to read more)"
            } else {
                "\n… (lines $from–$lastShown of $totalLines)"
            }
            slice.toString() + suffix
        } else if (text.length <= FILE_CHARS) {
            text
        } else {
            val prefix = text.take(FILE_CHARS)
            val shownLines = prefix.count { it == '\n' } + 1
            val totalLines = text.count { it == '\n' } + 1
            prefix + "\n… (file truncated at line $shownLines of $totalLines, ${text.length} characters total; use read_file with start_line=${shownLines + 1} to read more)"
        }
        return done(AgentTool.READ_FILE, target.display, shown, shown.take(DETAIL_CHARS))
    }

    private suspend fun searchFiles(query: String, path: String?): ToolOutcome {
        val target = path?.let { target(it) }
        if (target != null && target.outside && !mayRead(target.display, folder = true)) return rejected(AgentTool.SEARCH_FILES, query)
        val folder = target?.folder ?: workspace ?: throw WorkspaceException("no project folder is open: add <path> with a full folder path")
        val hits = folder.search(query, MAX_HITS)
        val text = if (hits.isEmpty()) {
            "no matches"
        } else {
            hits.joinToString("\n") { hit ->
                val shown = if (target != null && target.outside) target.folderPath(hit.path) else hit.path
                "$shown:${hit.line}: ${hit.text.trim().take(LINE_CHARS)}"
            }
        }
        return done(AgentTool.SEARCH_FILES, query, text, text.take(DETAIL_CHARS))
    }

    private suspend fun writeFile(path: String, content: String): ToolOutcome {
        val target = target(path)
        val original = if (target.folder.exists(target.path)) target.folder.read(target.path) else null
        val old = original?.let(::textOf)
        if (old != null && old.replace("\r\n", "\n") == content.replace("\r\n", "\n")) {
            return failed(
                AgentTool.WRITE_FILE,
                target.display,
                "no changes: ${target.display} already has this exact content. Do not call write_file with unchanged content — either edit only the lines that need to change, or move to the next task.",
            )
        }
        val diff = if (old == null) LineDiff.added(content) else LineDiff.of(old, content)
        if (!confirm(AgentTool.WRITE_FILE, target, diff)) return rejected(AgentTool.WRITE_FILE, target.display)
        checkedWrite(target, original, content.encodeToByteArray())
        return done(AgentTool.WRITE_FILE, target.display, "written ${target.display} (${content.lines().size} lines, ${content.length} chars); verified by reading the file", diff, verified = true)
    }

    private suspend fun editFile(
        path: String,
        old: String?,
        new: String,
        receivedArgs: Set<String> = emptySet(),
    ): ToolOutcome {
        val target = target(path)
        if (old.isNullOrEmpty()) {
            val got = receivedArgs.takeIf { it.isNotEmpty() }?.joinToString() ?: "none"
            return failed(
                AgentTool.EDIT_FILE,
                target.display,
                "missing <old> (received tags: $got): pass exact non-empty text from ${target.display} in old and replacement text in new",
            )
        }
        val original = target.folder.read(target.path)
        val text = textOf(original) ?: return failed(AgentTool.EDIT_FILE, target.display, "binary file, cannot be edited")
        val (effectiveText, effectiveOld, effectiveNew, usesCrLf) = if (text.windowedCount(old) == 0 && ("\r\n" in text || "\r\n" in old)) {
            EditStrings(text.replace("\r\n", "\n"), old.replace("\r\n", "\n"), new.replace("\r\n", "\n"), "\r\n" in text)
        } else {
            EditStrings(text, old, new, false)
        }
        val count = effectiveText.windowedCount(effectiveOld)
        if (count != 1) {
            val reason = if (count == 0) "<old> text was not found in ${target.display}" else "<old> text occurs $count times in ${target.display}, add more context"
            return failed(AgentTool.EDIT_FILE, target.display, reason)
        }
        val replaced = effectiveText.replaceFirst(effectiveOld, effectiveNew)
        val updated = if (usesCrLf) replaced.replace("\n", "\r\n") else replaced
        if (updated == text) {
            return failed(AgentTool.EDIT_FILE, target.display, "no changes: old and new produce identical file content. Read the file and supply the actual replacement.")
        }
        val diff = LineDiff.of(effectiveOld, effectiveNew)
        if (!confirm(AgentTool.EDIT_FILE, target, diff)) return rejected(AgentTool.EDIT_FILE, target.display)
        checkedWrite(target, original, updated.encodeToByteArray())
        return done(AgentTool.EDIT_FILE, target.display, "edited ${target.display}; verified by reading the file", diff, verified = true)
    }

    private suspend fun checkedWrite(target: FileTarget, original: ByteArray?, updated: ByteArray) = fileMutationLock.withLock {
        // Approval can stay open while the user's editor changes the file.
        val current = if (target.folder.exists(target.path)) target.folder.read(target.path) else null
        if (original == null && current != null || original != null && (current == null || !original.contentEquals(current))) {
            throw WorkspaceException("file changed while waiting for approval; read it again: " + target.display)
        }
        if (!target.outside) beforeProjectWrite(target.path, original, updated)
        target.folder.write(target.path, updated)
        if (!target.folder.read(target.path).contentEquals(updated)) throw WorkspaceException("write verification failed: " + target.display)
    }

    private data class EditStrings(val text: String, val old: String, val new: String, val usesCrLf: Boolean)

    private suspend fun runCommand(command: String, shell: Shell, folder: String?, timeoutSeconds: Long?): ToolOutcome {
        val root = workspace?.localPath
        val pc = computer
        val directory = when {
            folder == null -> root ?: checkNotNull(pc).homePath
            pc != null && pc.isAbsolute(folder) -> folder
            root != null -> "$root/$folder"
            else -> throw WorkspaceException("no project folder is open: <folder> must be a full path")
        }
        val timeoutMs = (timeoutSeconds ?: DEFAULT_COMMAND_SECONDS).coerceIn(MIN_COMMAND_SECONDS, MAX_COMMAND_SECONDS) * 1000
        val shellName = if (shell == Shell.POWERSHELL) "PowerShell" else "cmd"
        val where = if (folder == null && root != null) "" else "\n$directory"
        if (!ask(AgentTool.RUN_COMMAND, command, "$shellName$where\n\n$command")) return rejected(AgentTool.RUN_COMMAND, command)
        val tail = ArrayDeque<String>()
        var shownAt = 0L
        onRunning(RunningTool(AgentTool.RUN_COMMAND, command, ""))
        val result = try {
            // Строки приходят по очереди из одного потока чтения вывода.
            commands.run(directory, command, timeoutMs, shell) { line ->
                tail.addLast(line.take(LINE_CHARS * 2))
                while (tail.size > LIVE_LINES) tail.removeFirst()
                val text = tail.joinToString("\n")
                val now = currentTimeMillis()
                if (now - shownAt >= LIVE_INTERVAL_MS) {
                    shownAt = now
                    onRunning(RunningTool(AgentTool.RUN_COMMAND, command, text))
                }
            }
        } finally {
            onRunning(null)
        }
        val output = result.output.let { if (it.length <= OUTPUT_CHARS) it else "…" + it.takeLast(OUTPUT_CHARS) }
        val status = when {
            result.timedOut -> "timed out after ${timeoutMs / 1000} s (add <timeout> in seconds for longer commands)"
            else -> "exit code ${result.exitCode}"
        }
        val text = "$status\n$output".trim()
        val ok = !result.timedOut && result.exitCode == 0
        return ToolOutcome(text, AgentStep(AgentTool.RUN_COMMAND, command, text.take(DETAIL_CHARS), if (ok) AgentStepStatus.DONE else AgentStepStatus.FAILED))
    }

    private suspend fun systemInfo(): ToolOutcome {
        val text = checkNotNull(computer).systemInfo()
        return done(AgentTool.SYSTEM_INFO, "", text, text.take(DETAIL_CHARS))
    }

    private suspend fun openProgram(target: String, arguments: String): ToolOutcome {
        val title = listOf(target, arguments).filter { it.isNotBlank() }.joinToString(" ")
        if (!ask(AgentTool.OPEN_PROGRAM, title, title)) return rejected(AgentTool.OPEN_PROGRAM, title)
        checkNotNull(computer).open(target, arguments)
        return done(AgentTool.OPEN_PROGRAM, title, "opened $title", "")
    }

    /**
     * Инструмент MCP-сервера: аргументы — теги по именам параметров (числа, флаги, списки и объекты переводятся
     * по схеме инструмента) или один `<arguments>` с JSON. Спрашивает разрешения, если сервер не пометил инструмент
     * как только читающий.
     */
    private suspend fun mcp(tool: McpTool, call: ToolCall): ToolOutcome {
        val title = "${tool.serverName}: ${tool.name}"
        val arguments = mcpArguments(tool, call.args)
        val shown = arguments.entries.joinToString("\n") { (key, value) -> "$key: " + ((value as? JsonPrimitive)?.contentOrNull ?: value.toString()) }
        if (!tool.readOnly && !approve(PendingAction(newId(), AgentTool.MCP, title, shown.take(APPROVAL_CHARS)))) {
            return rejected(AgentTool.MCP, title)
        }
        val result = callMcp(tool, arguments)
        val text = result.text.let { if (it.length <= OUTPUT_CHARS) it else it.take(OUTPUT_CHARS) + "\n… (result truncated)" }
        val status = if (result.isError) AgentStepStatus.FAILED else AgentStepStatus.DONE
        return ToolOutcome(if (result.isError) "error: $text" else text, AgentStep(AgentTool.MCP, title, text.take(DETAIL_CHARS), status))
    }

    private fun mcpArguments(tool: McpTool, args: Map<String, String>): JsonObject {
        val types = tool.parameters.toMap()
        val whole = args["arguments"]?.takeIf { "arguments" !in types }
        if (whole != null) {
            (parseJson(whole) as? JsonObject)?.let { return it }
        }
        return JsonObject(
            args.mapValues { (name, raw) ->
                val value = raw.trim()
                when (types[name]) {
                    "integer" -> value.toLongOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(value)
                    "number" -> value.toDoubleOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(value)
                    "boolean" -> value.lowercase().toBooleanStrictOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(value)
                    "array", "object" -> parseJson(value) ?: JsonPrimitive(raw)
                    else -> JsonPrimitive(raw)
                }
            },
        )
    }

    private fun parseJson(text: String): JsonElement? = try {
        Json.parseToJsonElement(text.trim())
    } catch (e: SerializationException) {
        null
    }

    /**
     * Действие на экране с разрешения пользователя, затем новый снимок экрана — модель видит, что получилось.
     * Координаты в вызовах — в пикселях последнего снимка.
     */
    private suspend fun screenAction(tool: AgentTool, title: String, action: suspend (ScreenControl) -> ScreenCapture): ToolOutcome {
        val control = checkNotNull(screen)
        val store = checkNotNull(imageStore)
        if (tool != AgentTool.SCREENSHOT && scaleX == 0.0) {
            return failed(tool, title, "take a screenshot first: coordinates are pixels of the last screenshot")
        }
        val approved = if (window != null) {
            approve(PendingAction(newId(), tool, title, title, screenPreview = screenPreview.takeIf { tool != AgentTool.SCREENSHOT }))
        } else ask(tool, title, title)
        if (!approved) return rejected(tool, title)
        val capture = action(control)
        val image = try {
            store.save(capture.bytes)
        } catch (e: ImageException) {
            return failed(tool, title, "cannot read the screenshot: ${e.message}")
        }
        if (window != null) {
            desktopCaptures += image.fileName
            screenPreview = image.fileName
            screenshotWidth = image.width
            screenshotHeight = image.height
        }
        scaleX = capture.screenWidth.toDouble() / image.width.coerceAtLeast(1)
        scaleY = capture.screenHeight.toDouble() / image.height.coerceAtLeast(1)
        val done = if (tool == AgentTool.SCREENSHOT) "" else "done. "
        val text = "${done}Screenshot of the screen is attached (${image.width}×${image.height} pixels). " +
            "Give move_pointer, click and scroll coordinates in pixels of this screenshot: x from the left, y from the top."
        return ToolOutcome(
            result = text,
            step = AgentStep(tool, title, "", AgentStepStatus.DONE),
            images = listOf(PromptImage(id = image.id, path = store.path(image.fileName))),
            inputPerformed = tool in setOf(AgentTool.MOVE_POINTER, AgentTool.CLICK, AgentTool.TYPE_TEXT, AgentTool.PRESS_KEYS),
        )
    }

    private fun checkScreenshotPoint(x: Int, y: Int) {
        if (x !in 0 until screenshotWidth || y !in 0 until screenshotHeight) {
            throw WorkspaceException("Coordinates must be inside the last desktop screenshot. Take a new screenshot if needed.")
        }
    }

    private fun toScreen(x: Int, y: Int): Pair<Int, Int> = (x * scaleX).roundToInt() to (y * scaleY).roundToInt()

    private fun ToolCall.number(name: String): Int =
        arg(name).trim().substringBefore('.').filter { it.isDigit() || it == '-' }.toIntOrNull() ?: throw MissingArgument(name)

    /**
     * Чтение вне папки проекта: спрашивает один раз на папку — разрешённая папка (а для файла — папка, где он лежит)
     * читается без вопросов до конца ответа.
     */
    private suspend fun mayRead(display: String, folder: Boolean): Boolean {
        if (readableFolders.any { display == it || display.startsWith("$it/") || display.startsWith("$it\\") }) return true
        val tool = if (folder) AgentTool.LIST_FILES else AgentTool.READ_FILE
        if (!approve(PendingAction(newId(), tool, display, "", outsideProject = true))) return false
        readableFolders += if (folder) display.trimEnd('/', '\\') else parentOf(display)
        return true
    }

    /** Изменение файлов: в папке проекта без вопроса, если включено автоприменение; вне её — всегда с вопросом. */
    private suspend fun confirm(tool: AgentTool, target: FileTarget, detail: String): Boolean =
        (autoApplyEdits && !target.outside) ||
            approve(PendingAction(newId(), tool, target.display, detail.take(APPROVAL_CHARS), outsideProject = target.outside))

    private suspend fun ask(tool: AgentTool, title: String, detail: String): Boolean =
        approve(PendingAction(newId(), tool, title, detail.take(APPROVAL_CHARS)))

    private fun done(tool: AgentTool, title: String, result: String, detail: String, verified: Boolean = false) =
        ToolOutcome(result, AgentStep(tool, title, detail, AgentStepStatus.DONE, verified))

    private fun failed(tool: AgentTool, title: String, reason: String) =
        ToolOutcome("error: $reason", AgentStep(tool, title, reason, AgentStepStatus.FAILED))

    private fun rejected(tool: AgentTool, title: String) =
        ToolOutcome("the user rejected this action", AgentStep(tool, title, "", AgentStepStatus.REJECTED))

    private class MissingArgument(val name: String) : Exception("missing <$name>")

    private fun ToolCall.arg(name: String): String = optional(name) ?: throw MissingArgument(name)

    private fun ToolCall.optional(name: String): String? = args[name]?.trim()?.takeIf { it.isNotEmpty() }

    private fun ToolCall.optionalInt(name: String): Int? = optional(name)?.toIntOrNull()

    /** Значение аргумента без обрезки пробелов/отступов — для содержимого и фрагментов кода. */
    private fun ToolCall.rawOptional(vararg names: String): String? =
        names.firstNotNullOfOrNull { name -> args[name]?.takeIf { it.isNotEmpty() } }

    /** Полный путь к [relative] внутри папки цели (для файлов вне проекта модель видит полные пути). */
    private fun FileTarget.folderPath(relative: String): String {
        val separator = if ('\\' in display) '\\' else '/'
        val base = if (path == "." || path.isEmpty()) display else parentOf(display)
        return base.trimEnd('/', '\\') + separator + relative.replace('/', separator)
    }

    private fun parentOf(path: String): String {
        val cut = path.trimEnd('/', '\\').let { maxOf(it.lastIndexOf('/'), it.lastIndexOf('\\')) }
        return if (cut > 0) path.substring(0, cut) else path
    }

    private fun String.windowedCount(part: String): Int {
        if (part.isEmpty()) return 0
        var count = 0
        var index = indexOf(part)
        while (index >= 0) {
            count++
            index = indexOf(part, index + part.length)
        }
        return count
    }

    private companion object {
        const val PAGE_CHARS = 6_000
        const val FILE_CHARS = 12_000
        const val OUTPUT_CHARS = 6_000
        const val DETAIL_CHARS = 2_000
        const val APPROVAL_CHARS = 8_000
        const val LINE_CHARS = 200
        const val MAX_ENTRIES = 300
        val SKIPPED_FOLDERS = setOf(".git", ".gradle", ".idea", "build", "node_modules", ".venv", "venv", "__pycache__", ".kotlin")
        const val MAX_HITS = 50
        const val MAX_DOWNLOAD_BYTES = 50L * 1024 * 1024
        const val DEFAULT_COMMAND_SECONDS = 120L
        const val MIN_COMMAND_SECONDS = 5L

        /** Долгие команды (сборка, установка) — до часа, если модель укажет <timeout>. */
        const val MAX_COMMAND_SECONDS = 3_600L

        /** Сколько последних строк вывода видно, пока команда работает, и как часто они обновляются. */
        const val LIVE_LINES = 12
        const val LIVE_INTERVAL_MS = 250L

        /** Прокрутка по умолчанию: 5 щелчков колеса вниз. */
        const val DEFAULT_SCROLL = 5

        /** Текст файла в UTF-8 или `null`, если файл двоичный. */
        fun textOf(bytes: ByteArray): String? =
            if (bytes.take(8_000).any { it == 0.toByte() }) null else bytes.decodeToString()
    }
}

/** Простая построчная разница «было/стало» для подтверждения правок: общие строки по краям не показываются. */
object LineDiff {
    fun added(content: String): String = content.lines().joinToString("\n") { "+ $it" }

    fun of(old: String, new: String): String {
        val a = old.lines()
        val b = new.lines()
        var prefix = 0
        while (prefix < a.size && prefix < b.size && a[prefix] == b[prefix]) prefix++
        var suffix = 0
        while (suffix < a.size - prefix && suffix < b.size - prefix && a[a.size - 1 - suffix] == b[b.size - 1 - suffix]) suffix++
        val removed = a.subList(prefix, a.size - suffix).map { "- $it" }
        val added = b.subList(prefix, b.size - suffix).map { "+ $it" }
        if (removed.isEmpty() && added.isEmpty()) return "(no changes)"
        val header = if (prefix > 0) listOf("@@ line ${prefix + 1}") else emptyList()
        return (header + removed + added).joinToString("\n")
    }
}
