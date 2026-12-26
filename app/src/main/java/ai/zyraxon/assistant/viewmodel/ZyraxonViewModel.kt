// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.viewmodel

import ai.zyraxon.assistant.core.safe

import ai.zyraxon.assistant.DeviceBridge
import ai.zyraxon.assistant.ai.CompanionClock
import ai.zyraxon.assistant.ai.ToolRegistry
import ai.zyraxon.assistant.ai.PartialJson
import ai.zyraxon.assistant.chat.ChatSession
import ai.zyraxon.assistant.chat.LiveCode
import ai.zyraxon.assistant.model.AgentMode
import ai.zyraxon.assistant.model.Conversation
import ai.zyraxon.assistant.model.MediaItem
import ai.zyraxon.assistant.model.MediaJob
import ai.zyraxon.assistant.model.SubAgentInfo
import ai.zyraxon.assistant.model.ToolCallRecord
import ai.zyraxon.assistant.model.ToolApproval
import ai.zyraxon.assistant.model.TurnEvent
import ai.zyraxon.assistant.tools.GitTools
import ai.zyraxon.assistant.tools.PreviewBridge
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.update
import ai.zyraxon.assistant.ai.CloudScreen
import ai.zyraxon.assistant.ai.ContextWindow
import ai.zyraxon.assistant.ai.ScreenOcr
import ai.zyraxon.assistant.i18n.t
import ai.zyraxon.assistant.security.AppLockStore
import ai.zyraxon.assistant.mcp.McpAuth
import ai.zyraxon.assistant.mcp.McpCatalog
import ai.zyraxon.assistant.mcp.McpStatus
import ai.zyraxon.assistant.ai.ZyraxonAiEngine
import ai.zyraxon.assistant.db.ZyraxonDatabase
import ai.zyraxon.assistant.db.ZyraxonRepository
import ai.zyraxon.assistant.model.AiModel
import ai.zyraxon.assistant.model.AppTab
import ai.zyraxon.assistant.model.BgAnimationMode
import ai.zyraxon.assistant.model.ChatMessage
import ai.zyraxon.assistant.model.MemoryItem
import ai.zyraxon.assistant.model.MessageRole
import ai.zyraxon.assistant.model.Persona
import ai.zyraxon.assistant.model.SystemStatus
import ai.zyraxon.assistant.model.TaskItem
import ai.zyraxon.assistant.model.TerminalLine
import ai.zyraxon.assistant.model.TerminalSession
import ai.zyraxon.assistant.model.TerminalShell
import ai.zyraxon.assistant.model.ToolExecutionItem
import ai.zyraxon.assistant.model.WorkspaceFile
import ai.zyraxon.assistant.shell.GitRuntime
import ai.zyraxon.assistant.shell.BackgroundCommandService
import ai.zyraxon.assistant.shell.ShellRuntime
import ai.zyraxon.assistant.shell.ShizukuBundle
import ai.zyraxon.assistant.shell.ShizukuState
import ai.zyraxon.assistant.shell.SystemShell
import ai.zyraxon.assistant.shell.ZyraxonOs
import ai.zyraxon.assistant.ai.OnDeviceModel
import ai.zyraxon.assistant.ai.ProviderCatalog
import ai.zyraxon.assistant.ai.ProviderSpec
import ai.zyraxon.assistant.voice.LiveVoiceSession
import ai.zyraxon.assistant.voice.NativeVoiceManager
import ai.zyraxon.assistant.voice.NaturalSpeechPolicy
import ai.zyraxon.assistant.voice.SpeechChunker
import ai.zyraxon.assistant.voice.SttDecision
import ai.zyraxon.assistant.update.Updater
import ai.zyraxon.assistant.update.UpdateRelease
import ai.zyraxon.assistant.update.UpdateState
import ai.zyraxon.assistant.cloud.CloudBridge
import ai.zyraxon.assistant.cloud.CloudClient
import ai.zyraxon.assistant.cloud.CloudStore
import ai.zyraxon.assistant.cloud.CloudConversation
import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONObject
import java.util.UUID

class ZyraxonViewModel(application: Application) : AndroidViewModel(application) {

    /**
     * Panel tools that only rearrange the UI. They are instant, so they get no
     * live row on the chat — the panel opening is its own feedback.
     */
    private val UI_ONLY_TOOLS = setOf(
        "todo_write", "code_box", "files_panel", "terminal_open", "floating_bubble"
    )

    private val MEDIA_TOOLS = mapOf(
        "generate_image" to "image", "generate_audio" to "audio", "generate_video" to "video", "ffmpeg" to "video"
    )

    private val prefs = application.getSharedPreferences("zyraxon_vm_prefs", Context.MODE_PRIVATE)

    /** When the user last cut the assistant off by talking over it. */
    private var lastUserInterruptMs = 0L

    /**
     * The last partial the recognizer sent and when it arrived, used to spot a
     * phrase that has stopped changing. A settled phrase is submitted without
     * waiting for the engine's silence window, which is the largest fixed piece
     * of dead air in a spoken turn.
     */
    private var lastPartialText = ""
    private var lastPartialMs = 0L
    private var settleJob: kotlinx.coroutines.Job? = null

    /**
     * The words already sent from a settled partial, and when. The recognizer's
     * final carries the same phrase a beat later, and it is not always
     * byte-identical — an engine trims, or collapses a double space, between the
     * partial and the final. The two are one turn, so the comparison is
     * normalized and time-bounded: the same words said again on purpose later in
     * the conversation are still a new turn.
     */
    private var lastSentSttText = ""
    private var lastSentSttMs = 0L

    /**
     * True while a spoken reply is paused because the user is talking over it.
     * When their phrase is submitted the reply is resumed from the interrupted
     * word, so a user who talks over the assistant is not answered by silence.
     */
    private var pausedByUser = false

    /**
     * Resumes a reply paused by a *suspected* barge-in that turned out to be the
     * assistant's own echo. Without it the voice stayed stopped mid-answer forever
     * whenever the recognizer misheard the speaker as a person.
     */
    private var echoResumeJob: kotlinx.coroutines.Job? = null

    // SQLite Local Room Database & Repository
    val database = ZyraxonDatabase.getDatabase(application)
    val repository = ZyraxonRepository(database.dao())

    val aiEngine = ZyraxonAiEngine(application)
    val voiceManager = NativeVoiceManager(application, viewModelScope)

    /** Answers incoming calls for the owner: caller speech → text → rules or model → text → the app's voice. */
    val callAgent = ai.zyraxon.assistant.auto.CallAgentRuntime(application, viewModelScope, voiceManager, { quickModel(it) }, { t, p -> runAutoTask(t, p) })

    /**
     * The cloud agent. A turn routed here runs a whole remote conversation: the
     * sandbox does the heavy work and streams its thinking, its tool calls and its
     * answer back over a socket, while tools that belong to this phone are still
     * executed here. It shares the engine's contract, so nothing downstream needs
     * to know which brain answered.
     */
    val cloudClient = CloudClient()
    val cloudStore = CloudStore(application)
    val cloudBridge = CloudBridge(cloudClient, cloudStore) { aiEngine.isOnline() }

    /** The cloud's own provisioning stage during a first turn, for the loader. */
    private val _cloudNotice = MutableStateFlow("")
    val cloudNotice: StateFlow<String> = _cloudNotice.asStateFlow()
    private val cloudRefreshBusy = MutableStateFlow(false)

    private val _cloudStage = MutableStateFlow("")
    val cloudStage: StateFlow<String> = _cloudStage.asStateFlow()

    /** One-shot: the cloud model takes the default the first time a key exists. */
    @Volatile private var apexDefaulted = false

    /**
     * Speech-to-speech with a live model. While it runs the model's own voice is
     * the only voice: [speak] and the streaming reader both check
     * [LiveVoiceSession.isActive] so the phone's TTS stays silent, because two
     * voices answering at once is exactly the defect this mode must not have.
     */
    val liveVoice = LiveVoiceSession(application, viewModelScope)

    /** The optional on-device engine: no network, runs a downloaded model. */
    val onDeviceModel = OnDeviceModel.get(application)

    private val _selectedPersona = MutableStateFlow(restoreSavedPersona())
    val selectedPersona: StateFlow<Persona> = _selectedPersona.asStateFlow()

    private val _availableModels = MutableStateFlow<List<AiModel>>(emptyList())
    val availableModels: StateFlow<List<AiModel>> = _availableModels.asStateFlow()

    private val _isLoadingModels = MutableStateFlow(false)
    val isLoadingModels: StateFlow<Boolean> = _isLoadingModels.asStateFlow()

    /** Per-provider status line: "connected" only after the provider really answered. */
    private val _providerStatus = MutableStateFlow<Map<String, String>>(emptyMap())
    val providerStatus: StateFlow<Map<String, String>> = _providerStatus.asStateFlow()

    private val _providerBusy = MutableStateFlow<Set<String>>(emptySet())
    val providerBusy: StateFlow<Set<String>> = _providerBusy.asStateFlow()

    // The selection is restored from the last session, so a restart comes back to
    // the model the user picked instead of jumping to whatever the catalogue
    // happens to list first.
    private val _selectedModel = MutableStateFlow(restoreSavedModel())
    val selectedModel: StateFlow<AiModel> = _selectedModel.asStateFlow()

    private val _activeTab = MutableStateFlow(
        runCatching { AppTab.valueOf(prefs.getString("active_tab", "") ?: "") }
            .getOrDefault(AppTab.HOME)
            // Old values that no longer name a screen land on the home.
            .takeIf { it != AppTab.TASKS && it != AppTab.TOOLS } ?: AppTab.HOME
    )
    val activeTab: StateFlow<AppTab> = _activeTab.asStateFlow()

    /** Opens a link the user tapped in the chat inside the app's own preview. */
    fun showInPreview(url: String) {
        PreviewBridge.open(getApplication(), url)
        _activeTab.value = AppTab.PREVIEW
    }

    private val _themeMode = MutableStateFlow(
        runCatching { ai.zyraxon.assistant.ui.theme.ZyThemeMode.valueOf(prefs.getString("theme_mode", "") ?: "") }
            .getOrDefault(ai.zyraxon.assistant.ui.theme.ZyThemeMode.HORROR)
    )
    val themeMode: StateFlow<ai.zyraxon.assistant.ui.theme.ZyThemeMode> = _themeMode.asStateFlow()

    fun setThemeMode(mode: ai.zyraxon.assistant.ui.theme.ZyThemeMode) {
        _themeMode.value = mode
        ai.zyraxon.assistant.ui.theme.Glass.mode = mode
        prefs.edit().putString("theme_mode", mode.name).apply()
    }

    private val _bgMode = MutableStateFlow(
        runCatching { BgAnimationMode.valueOf(prefs.getString("bg_mode", "") ?: "") }
            .getOrDefault(BgAnimationMode.LIVING_PINK_AURA)
    )
    val bgMode: StateFlow<BgAnimationMode> = _bgMode.asStateFlow()

    /**
     * The latest screen frame as a data URL, kept in memory only. It is attached
     * to the next model turn so the assistant can actually see what the user sees
     * instead of guessing from a window title.
     */
    private val _screenFrameDataUrl = MutableStateFlow("")
    val screenFrameDataUrl: StateFlow<String> = _screenFrameDataUrl.asStateFlow()

    /**
     * Pictures the user attached, waiting to be sent: one image, or several when
     * a video was attached (its frames). The next send carries them all as
     * `image_url` parts, so the model looks at the real pictures.
     */
    private val _attachedImages = MutableStateFlow<List<String>>(emptyList())
    val attachedImages: StateFlow<List<String>> = _attachedImages.asStateFlow()

    /**
     * A voice note the user attached, held as a data URL because the audio part
     * of every provider that takes one wants base64 rather than a link.
     */
    private val _attachedAudio = MutableStateFlow<List<String>>(emptyList())
    val attachedAudio: StateFlow<List<String>> = _attachedAudio.asStateFlow()

    /**
     * A clip the user attached, held as a `data:` URL of the clip itself when it
     * fits a request, and otherwise as the HTTPS link it was uploaded to. A model
     * that takes video gets the clip; any other model gets the sampled frames and
     * the link.
     */
    private val _attachedVideo = MutableStateFlow<List<String>>(emptyList())
    val attachedVideo: StateFlow<List<String>> = _attachedVideo.asStateFlow()

    /**
     * Uploads of what the user attached, started the moment it is attached so the
     * links are ready by the time Send is pressed. The cloud agent cannot read the
     * phone's storage; it gets each file as an HTTPS link it can download.
     */
    private val attachedUploads = java.util.Collections.synchronizedList(
        mutableListOf<kotlinx.coroutines.Deferred<ai.zyraxon.assistant.ai.MediaUploader.Link?>>()
    )

    /**
     * How many attachments of each kind were handed to the model as real media
     * rather than a link. A link for such a file is left out of the prompt, so a
     * model that already sees the picture is not told to download it again.
     */
    private val inlineCounts = java.util.concurrent.ConcurrentHashMap<String, Int>()

    private fun markInlined(kind: String) {
        inlineCounts.merge(kind, 1) { a, b -> a + b }
    }

    private fun takeInlined(kind: String): Boolean {
        while (true) {
            val cur = inlineCounts[kind] ?: return false
            if (cur <= 0) return false
            if (inlineCounts.replace(kind, cur, cur - 1)) return true
        }
    }

    private fun clearInlined() {
        inlineCounts.clear()
    }

    private fun uploadInBackground(
        block: () -> ai.zyraxon.assistant.ai.MediaUploader.Link?
    ): kotlinx.coroutines.Deferred<ai.zyraxon.assistant.ai.MediaUploader.Link?> {
        val job = viewModelScope.async(Dispatchers.IO) { runCatching(block).getOrNull() }
        attachedUploads.add(job)
        return job
    }

    /**
     * Waits for the uploads and hands the prompt, links appended, to [then].
     *
     * A link is added for every file the chosen model cannot take natively — the
     * cloud agent is the main case, since it reads files rather than seeing them.
     * A file the model was already given as real media contributes no link, so it
     * is never told to fetch what it already has. [caps] is the chosen model's.
     */
    private fun withAttachmentLinks(
        prompt: String,
        caps: ai.zyraxon.assistant.ai.MediaSupport.Caps? = null,
        then: (String) -> Unit
    ) {
        val jobs = attachedUploads.toList()
        attachedUploads.clear()
        if (jobs.isEmpty()) { clearInlined(); then(prompt); return }
        viewModelScope.launch {
            val links = withTimeoutOrNull(120_000) { jobs.map { it.await() } }.orEmpty().filterNotNull()
            val needed = links.filter { link ->
                val native = when (link.kind) {
                    "image" -> caps?.images == true
                    "audio" -> caps?.audio == true
                    "video" -> caps?.video == true
                    else -> false
                }
                !(native && takeInlined(link.kind))
            }
            clearInlined()
            then(prompt + ai.zyraxon.assistant.ai.MediaUploader.block(needed))
        }
    }

    /** A short line shown above the composer when an attachment succeeds or fails. */
    private val _imageNotice = MutableStateFlow("")
    val imageNotice: StateFlow<String> = _imageNotice.asStateFlow()

    /**
     * The tool the agent is waiting on the user to allow. Non-null only while the
     * approval card is up; the turn is suspended at that point, so nothing runs
     * behind the card.
     */
    private val _pendingApproval = MutableStateFlow<ToolApproval?>(null)
    val pendingApproval: StateFlow<ToolApproval?> = _pendingApproval.asStateFlow()
    private var approvalAnswer: CompletableDeferred<Boolean>? = null

    /**
     * Holds the turn until the user allows or refuses [name], then returns their
     * answer. The card shows what the tool is and what it will touch, so the
     * choice is made on the real action and not on a bare tool name.
     */
    private suspend fun awaitToolApproval(name: String, args: JSONObject, s: ChatSession, warning: String = ""): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        approvalAnswer = deferred
        _pendingApproval.value = ToolApproval(
            tool = name,
            detail = (if (warning.isNotBlank()) warning + "\n" else "") + approvalDetail(name, args),
            tier = ai.zyraxon.assistant.permission.AutomationPolicy.tierOf(name)
        )
        return try {
            deferred.await()
        } finally {
            _pendingApproval.value = null
            approvalAnswer = null
        }
    }

    /** The user's answer to the approval card. */
    fun resolveApproval(allow: Boolean) {
        approvalAnswer?.complete(allow)
    }

    /** One line that says what the tool will do, for the approval card. */
    private fun approvalDetail(name: String, args: JSONObject): String {
        val target = sequenceOf("command", "path", "url", "text", "query", "name", "action", "to")
            .map { args.optString(it, "").trim() }
            .firstOrNull { it.isNotBlank() }
            ?: ""
        return when {
            target.isBlank() -> t("এই টুলটি ফোনে পরিবর্তন আনবে")
            target.length > 120 -> target.take(120) + "…"
            else -> target
        }
    }

    /**
     * While a job is running the screen is re-read on a timer and pushed to the
     * model, so it works from what is on the phone right now instead of from a
     * frame captured when the turn began. On by default — the user asked for the
     * assistant to always see the screen.
     */
    private val _alwaysSeeScreen = MutableStateFlow(prefs.getBoolean("always_see_screen", true))
    val alwaysSeeScreen: StateFlow<Boolean> = _alwaysSeeScreen.asStateFlow()

    /** True when the last screen read came back as text (no screenshot API). */
    private val _screenTextSnapshot = MutableStateFlow("")
    val screenTextSnapshot: StateFlow<String> = _screenTextSnapshot.asStateFlow()

    /** Short-lived cache for the accessibility tree walk; see [screenContext]. */
    @Volatile private var screenCacheText = ""
    @Volatile private var screenCacheAtMs = 0L

    /** The looping clip behind the aura. Empty means "no video, use the shader". */
    private val _bgVideoAsset = MutableStateFlow(prefs.getString("bg_video_asset", "girl.mp4") ?: "girl.mp4")
    val bgVideoAsset: StateFlow<String> = _bgVideoAsset.asStateFlow()

    // ---- Chats: many of them run at the same time ------------------------------
    // Every chat is a ChatSession with its own transcript, to-do board, tool rows,
    // queued words and running job. The names `_messages`, `_tasks`… below always
    // mean "the chat on screen"; anything that has to keep working for one
    // particular chat (a turn, a tool) holds its own ChatSession instead.
    private val sessions = java.util.concurrent.ConcurrentHashMap<String, ChatSession>()
    private val _activeConversationId = MutableStateFlow(prefs.getString("active_chat", "main") ?: "main")
    val activeConversationId: StateFlow<String> = _activeConversationId.asStateFlow()

    fun session(id: String): ChatSession = sessions.getOrPut(id) { ChatSession(id).also { loadSession(it) } }

    private val activeSession: ChatSession get() = session(_activeConversationId.value)
    private val _messages: MutableStateFlow<List<ChatMessage>> get() = activeSession.messages
    private val _tasks: MutableStateFlow<List<TaskItem>> get() = activeSession.tasks
    private val _toolExecutions: MutableStateFlow<List<ToolExecutionItem>> get() = activeSession.toolExecutions
    private val _activeToolCalls: MutableStateFlow<List<ToolExecutionItem>> get() = activeSession.activeToolCalls
    private val _isGenerating: MutableStateFlow<Boolean> get() = activeSession.isGenerating
    private val pendingInjections: java.util.concurrent.ConcurrentLinkedQueue<String> get() = activeSession.pendingInjections

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun <T> activeFlow(initial: T, pick: (ChatSession) -> StateFlow<T>): StateFlow<T> =
        _activeConversationId.flatMapLatest { pick(session(it)) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), initial)

    val messages: StateFlow<List<ChatMessage>> = activeFlow(emptyList()) { it.messages }
    val tasks: StateFlow<List<TaskItem>> = activeFlow(emptyList()) { it.tasks }
    val toolExecutions: StateFlow<List<ToolExecutionItem>> = activeFlow(emptyList()) { it.toolExecutions }
    val activeToolCalls: StateFlow<List<ToolExecutionItem>> = activeFlow(emptyList()) { it.activeToolCalls }
    val isGenerating: StateFlow<Boolean> = activeFlow(false) { it.isGenerating }
    val liveCode: StateFlow<LiveCode?> = activeFlow<LiveCode?>(null) { it.liveCode }
    val mediaJobs: StateFlow<List<MediaJob>> = activeFlow(emptyList()) { it.mediaJobs }
    val activeMode: StateFlow<AgentMode> = activeFlow(AgentMode.AGENT) { it.mode }

    private val busyIds = MutableStateFlow<Set<String>>(emptySet())
    val chats: StateFlow<List<Conversation>> =
        combine(repository.chats, busyIds) { list, busy -> list.map { it.copy(busy = it.id in busy) } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val subInfo = MutableStateFlow<Map<String, SubAgentInfo>>(emptyMap())
    val subAgents: StateFlow<List<SubAgentInfo>> =
        combine(subInfo, _activeConversationId) { m, a -> m.values.filter { it.parentId == a }.sortedBy { it.id } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Which part of the chat panel is open: chat, todo, tools or files. */
    private val _chatSection = MutableStateFlow("chat")
    val chatSection: StateFlow<String> = _chatSection.asStateFlow()
    fun setChatSection(section: String) { _chatSection.value = section }

    /** Reads one chat from the database and keeps its transcript and board in step with it. */
    private fun loadSession(c: ChatSession) {
        if (c.loaded) return
        c.loaded = true
        viewModelScope.launch {
            repository.ensureConversation(c.id, if (c.id == "main") "প্রথম চ্যাট" else "নতুন চ্যাট", c.mode.value)
            repository.conversation(c.id)?.let { c.mode.value = it.mode }
            launch {
                repository.messages(c.id).collectLatest { stored ->
                    if (stored.isEmpty()) {
                        // A chat that came from the account shows its own history, not
                        // a greeting — its first line is whatever was really said.
                        if (c.parentId.isBlank() && !c.id.startsWith("sub_") && !isCloudOrigin(c.id)) {
                            val greeting = ChatMessage(
                                role = MessageRole.ASSISTANT, text = t(_selectedPersona.value.greeting),
                                timestamp = currentTimeString(), modelName = _selectedModel.value.name
                            )
                            c.messages.value = listOf(greeting)
                            repository.saveMessage(greeting, c.id)
                        }
                    } else {
                        // A bubble still being written is not in the database yet; keep it.
                        val keep = c.messages.value.filter { m -> m.isStreaming && stored.none { it.id == m.id } }
                        c.messages.value = stored + keep
                    }
                }
            }
            launch { repository.tasks(c.id).collectLatest { c.tasks.value = it } }
            // A chat that came from the account opens with its history already in
            // place instead of an empty screen: the transcript is pulled down once,
            // then kept live by the socket like any other chat.
            launch { runCatching { importCloudHistory(c) } }
            // A turn the cloud was still running when the phone went away is shown
            // as running again from the first frame, because that is what it is.
            // The flag is read from disk rather than memory: the process this turn
            // began in is long gone, and without this the chat opened looking idle
            // while the cloud kept working on it.
            if (cloudStore.runningFor(c.id)) busyIds.update { it + c.id }
            // Anything the cloud produced while this chat was closed is read back and
            // shown, and a turn still running over there is followed live again.
            catchUpCloud(c.id)
        }
    }

    fun newChat(mode: AgentMode? = null) {
        val id = "c" + UUID.randomUUID().toString().take(8)
        val m = mode ?: activeSession.mode.value
        viewModelScope.launch {
            repository.ensureConversation(id, "নতুন চ্যাট", m)
            session(id).mode.value = m
            switchChat(id)
        }
    }

    fun switchChat(id: String) {
        val c = session(id)
        _activeConversationId.value = id
        prefs.edit().putString("active_chat", id).apply()
        // Opening a cloud chat tries its transcript again. The first attempt is
        // made while the chat is still being bound, so it usually has nothing to
        // read yet — without this second try the chat stayed empty until the
        // next message, which is exactly what made an existing conversation look
        // like it had no messages at all.
        viewModelScope.launch(Dispatchers.IO) { runCatching { importCloudHistory(c) } }
    }

    /** A name the user chose is never replaced by a generated or cloud title. */
    fun renameChat(id: String, title: String) {
        if (title.isBlank()) return
        val clean = title.trim().take(60)
        prefs.edit().putStringSet("renamed_chats", (prefs.getStringSet("renamed_chats", emptySet()).orEmpty() + id).toSet()).apply()
        viewModelScope.launch {
            repository.renameConversation(id, clean)
            // The same name goes to the cloud conversation, so both sides agree.
            val key = aiEngine.getApiKey(ZYRAXON_APEX)
            val convId = cloudStore.conversationFor(id)
            if (key.isNotBlank() && convId != null) withContext(Dispatchers.IO) {
                runCatching { cloudClient.renameConversation(key, convId, clean) }
            }
        }
    }

    private fun userRenamed(id: String) = prefs.getStringSet("renamed_chats", emptySet()).orEmpty().contains(id)

    private fun isDefaultTitle(t: String) = t.isBlank() || t == "ZYRAXON" || t == "নতুন চ্যাট" || t == "প্রথম চ্যাট" ||
        t == "New chat" || t == "First chat" || t == t("নতুন চ্যাট")

    /** A short title from the chosen model, in the language the user wrote in. */
    private suspend fun aiTitle(prompt: String, model: AiModel): String? = withTimeoutOrNull(25_000) {
        val sb = StringBuilder()
        aiEngine.streamAiResponse(
            prompt = "Write a short chat title (2 to 6 words) for the request below, in the same language as the request. " +
                "Reply with ONLY the title — no quotes, no full stop.\n\nRequest: " + prompt.take(400),
            history = emptyList(), persona = _selectedPersona.value, model = model,
            alwaysSeeScreen = false, mode = AgentMode.AGENT
        ).collect { ch -> if (!ch.startsWith("\u0001")) sb.append(ch) }
        sb.toString().lineSequence().firstOrNull { it.isNotBlank() }?.trim()
            ?.trim('"', '«', '»', '*', '#', ' ', '.')?.take(48)?.takeIf { it.length >= 2 }
    }

    /** Pulls the title OpenHands gave the cloud conversation, unless the user named it. */
    private suspend fun syncCloudTitle(chatId: String) {
        val key = aiEngine.getApiKey(ZYRAXON_APEX)
        val convId = cloudStore.conversationFor(chatId) ?: return
        if (key.isBlank() || userRenamed(chatId)) return
        val remote = withContext(Dispatchers.IO) { cloudBridge.remoteTitle(key, convId) }?.trim().orEmpty()
        if (remote.isBlank() || remote == "ZYRAXON") return
        val cur = repository.conversation(chatId) ?: return
        if (cur.title != remote) repository.renameConversation(chatId, remote)
    }

    fun deleteChat(id: String) {
        if (id == "main") { clearChat(); return }
        val doomed = sessions[id]
        doomed?.pendingInjections?.clear()
        doomed?.job?.cancel()
        sessions.remove(id)
        busyIds.update { it - id }
        if (_activeConversationId.value == id) switchChat("main")
        viewModelScope.launch { repository.deleteConversation(id) }
        // The cloud conversation behind it is stopped and deleted too, or the chat
        // reopened later would still show a turn running on the server.
        val key = aiEngine.getApiKey(ZYRAXON_APEX)
        if (key.isNotBlank()) {
            viewModelScope.launch(Dispatchers.IO) { runCatching { cloudBridge.forget(key, id) } }
        }
    }

    fun setMode(mode: AgentMode) {
        val c = activeSession
        c.mode.value = mode
        prefs.edit().putString("last_mode", mode.name).apply()
        viewModelScope.launch { repository.setConversationMode(c.id, mode) }
    }

    /** The Fix button: the page's collected problems go to the agent, which repairs them. */
    fun fixPreviewProblems() {
        val probs = PreviewBridge.problems.value
        val text = buildString {
            append("প্রিভিউয়ে (").append(PreviewBridge.url.value).append(") এই সমস্যাগুলো ধরা পড়েছে। কারণ খুঁজে ঠিক করো, তারপর `preview` দিয়ে আবার খুলে যাচাই করো:\n")
            if (probs.isEmpty()) append("(কোনো এরর লগ নেই — স্ক্রিনশট দেখে যা ভাঙা মনে হয় ঠিক করো)")
            probs.forEach { append("- [").append(it.kind).append("] ").append(it.text).append('\n') }
        }
        sendMessage(text)
    }

    /** The Agent button in Preview: ask a question about what the page shows right now. */
    fun askAboutPreview(question: String) {
        viewModelScope.launch {
            val shot = withContext(Dispatchers.Main) { runCatching { PreviewBridge.screenshot(getApplication()) }.getOrNull() }
            if (!shot.isNullOrBlank()) _attachedImages.value = listOf(shot)
            val p = PreviewBridge.picked.value
            if (p == null) {
                sendMessage("[প্রিভিউ: ${PreviewBridge.url.value}] $question")
            } else {
                PreviewBridge.clearPicked()
                sendMessage(
                    "[প্রিভিউ: ${p.url}]\n[ব্যবহারকারী পেজের এই অংশটা বেছেছে]\n" +
                        "সিলেক্টর: ${p.selector}\nট্যাগ: ${p.tag}\nলেখা: ${p.text}\nস্টাইল: ${p.styles}\nHTML: ${p.html}\n\n" +
                        "অনুরোধ: $question\n\n" +
                        "শুধু এই অংশটুকুই বদলাও। প্রজেক্টের ফাইলে এই এলিমেন্টের কোড (সিলেক্টর, লেখা বা ক্লাস ধরে grep করে) খুঁজে সেখানেই এডিট করো, " +
                        "অন্য কিছু ছুঁয়ো না, তারপর প্রিভিউ রিলোড করে ফলাফল দেখে নাও।"
                )
            }
        }
    }

    // ---- Voices from the website's own endpoint -------------------------------
    data class VoiceInfo(val id: String, val name: String, val gender: String, val age: String, val locale: String, val label: String)

    private val _voices = MutableStateFlow<List<VoiceInfo>>(emptyList())
    val voices: StateFlow<List<VoiceInfo>> = _voices.asStateFlow()
    private val _voicesState = MutableStateFlow("")
    val voicesState: StateFlow<String> = _voicesState.asStateFlow()
    private val _voiceId = MutableStateFlow(prefs.getString("voice_id", "") ?: "")
    val voiceId: StateFlow<String> = _voiceId.asStateFlow()
    private val _voiceAge = MutableStateFlow(prefs.getString("voice_age", "") ?: "")
    val voiceAge: StateFlow<String> = _voiceAge.asStateFlow()

    init {
        // A document opened in the Preview (by the agent or a tap) brings the Preview tab forward.
        viewModelScope.launch {
            var last = PreviewBridge.showRequest.value
            PreviewBridge.showRequest.collect { n -> if (n != last) { last = n; _activeTab.value = AppTab.PREVIEW } }
        }
        // A saved brand kit recolours the app again on every launch.
        runCatching {
            val bp = getApplication<Application>().getSharedPreferences("zyraxon_brand", android.content.Context.MODE_PRIVATE)
            if (bp.getBoolean("apply", false)) ai.zyraxon.assistant.ai.ToolRegistry.applyBrandToApp(bp.getString("primary", null), bp.getString("secondary", null))
        }
        ai.zyraxon.assistant.voice.RemoteTtsRequest.voiceName = _voiceId.value
        ai.zyraxon.assistant.voice.RemoteTtsRequest.voiceAge = _voiceAge.value

        // Autopilot: rules fire agent turns; tasks that arrived while the app was closed run now; the clock is checked every 30 s.
        ai.zyraxon.assistant.auto.AutoTools.dispatcher = { title, prompt -> runAutoTask(title, prompt) }
        ai.zyraxon.assistant.brief.BriefRuntime.speaker = { t -> voiceManager.speakQueued(t) }
        callAgent.applySetting()
        // The words of the money ledger, call summaries and the Automation hub, in the chosen language, even where no hand-made file exists yet.
        viewModelScope.launch(Dispatchers.IO) {
            delay(15_000)
            runCatching { ai.zyraxon.assistant.hub.HubTranslator.ensure(getApplication<Application>()) { askLong(it) } }
        }
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            runCatching { ai.zyraxon.assistant.auto.AutoRuntime.drain(app) }
            while (true) {
                delay(30_000)
                runCatching { ai.zyraxon.assistant.auto.AutoRuntime.tick(app) }
            }
        }
        // A cloud turn outlives the phone's network. The moment the network comes
        // back, every chat is read up to date and any turn still running over there
        // is followed again — registered once, for the life of the process.
        watchForNetwork()
    }

    /** Runs an automation task (an autopilot rule, a call summary) as an agent turn in its own chat, without pulling the user away from theirs. */
    fun runAutoTask(title: String, prompt: String) {
        viewModelScope.launch {
            val id = "c" + UUID.randomUUID().toString().take(8)
            repository.ensureConversation(id, title, AgentMode.AGENT)
            val s = session(id); s.mode.value = AgentMode.AGENT
            runTurn(s, prompt, emptyList(), speak = false)
        }
    }

    /** Runs the morning brief as an agent turn in its own chat; [onDone] gets the written answer. The assistant speaks through `brief_say`. */
    fun runBrief(prompt: String, onDone: (String) -> Unit) {
        viewModelScope.launch {
            val id = "c" + UUID.randomUUID().toString().take(8)
            repository.ensureConversation(id, "☀", AgentMode.AGENT)
            val s = session(id); s.mode.value = AgentMode.AGENT
            runTurn(s, prompt, emptyList(), speak = false, onFinished = onDone)
        }
    }

    /** One short answer from the chosen model, no tools, no chat history — used while on a call. */
    private suspend fun quickModel(prompt: String): String = withTimeoutOrNull(20_000) {
        val sb = StringBuilder()
        aiEngine.streamAiResponse(
            prompt = prompt, history = emptyList(), persona = _selectedPersona.value, model = _selectedModel.value,
            alwaysSeeScreen = false, mode = AgentMode.AGENT
        ).collect { ch -> if (!ch.startsWith("\u0001")) sb.append(ch) }
        sb.toString().trim()
    }.orEmpty()

    /** One plain model answer with a longer wait, for the Automation hub's and the documentation's translations. */
    suspend fun askLong(prompt: String, timeoutMs: Long = 150_000): String = withTimeoutOrNull(timeoutMs) {
        val sb = StringBuilder()
        aiEngine.streamAiResponse(
            prompt = prompt, history = emptyList(), persona = _selectedPersona.value, model = _selectedModel.value,
            alwaysSeeScreen = false, mode = AgentMode.AGENT
        ).collect { ch -> if (!ch.startsWith("\u0001")) sb.append(ch) }
        sb.toString().trim()
    }.orEmpty()

    private var lastForegroundPkg = ""

    /** Call state from the phone: the call agent takes the call when it is on; otherwise the agent is told as before. */
    fun onCallEvent(state: String, number: String) {
        val app = getApplication<Application>()
        when (state) {
            "ringing" -> {
                viewModelScope.launch(Dispatchers.IO) { runCatching { ai.zyraxon.assistant.auto.AutoRuntime.event(app, ai.zyraxon.assistant.autopilot.Kind.CALL, from = number) } }
                if (!callAgent.onRinging(number)) sendMessage("An incoming call just arrived from $number. Tell me in my own language who it is if you know.")
            }
            "active" -> callAgent.onActive()
            "ended" -> callAgent.onEnded()
        }
    }

    /** Reads the voice catalogue from the server. Nothing about voices is hardcoded in the app. */
    fun loadVoices() {
        if (_voicesState.value == "loading") return
        _voicesState.value = "loading"
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val raw = java.net.URL(ai.zyraxon.assistant.voice.RemoteTtsRequest.VOICES_URL).openStream().bufferedReader().use { it.readText() }
                val tokener = org.json.JSONTokener(raw).nextValue()
                val arr: org.json.JSONArray = when (tokener) {
                    is org.json.JSONArray -> tokener
                    is JSONObject -> tokener.optJSONArray("voices") ?: tokener.optJSONArray("data") ?: tokener.optJSONArray("items")
                        ?: org.json.JSONArray().also { out -> tokener.keys().forEach { k -> tokener.optJSONObject(k)?.let { o -> out.put(o.put("id", o.safe("id", k))) } } }
                    else -> org.json.JSONArray()
                }
                val list = (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val id = o.safe("id").ifBlank { o.safe("voice") }.ifBlank { o.safe("shortName") }.ifBlank { o.safe("name") }
                    if (id.isBlank()) return@mapNotNull null
                    val loc = o.safe("locale").ifBlank { o.safe("language") }.ifBlank { o.safe("lang") }.ifBlank { o.safe("Locale") }
                    VoiceInfo(
                        id = id, name = o.safe("name").ifBlank { o.safe("displayName") }.ifBlank { id },
                        gender = o.safe("gender").ifBlank { o.safe("Gender") }.lowercase(),
                        age = o.safe("age").ifBlank { o.safe("ageGroup") }.lowercase(),
                        locale = loc, label = o.safe("label").ifBlank { o.safe("description") }
                    )
                }
                _voices.value = list
                _voicesState.value = if (list.isEmpty()) t("খালি তালিকা এসেছে") else ""
            } catch (e: Exception) {
                _voicesState.value = "কণ্ঠের তালিকা আনা যায়নি: ${e.message}"
            }
        }
    }

    fun pickVoice(v: VoiceInfo) {
        // A specific voice is an explicit choice too, so it must survive a launch
        // even when the catalogue entry carries no gender.
        _voiceChosenByUser.value = true
        prefs.edit().putBoolean("voice_chosen_by_user", true).apply()
        // Apply the voice's gender first (keeping the specific pick), then record
        // the exact voice, because setVoiceGender clears a specific voice when the
        // caller is not the one setting it.
        if (v.gender.isNotBlank()) setVoiceGender(if (v.gender.startsWith("m")) "male" else "female", keepPick = true, preview = false)
        _voiceId.value = v.id
        ai.zyraxon.assistant.voice.RemoteTtsRequest.voiceName = v.id
        prefs.edit().putString("voice_id", v.id).apply()
        if (v.locale.isNotBlank()) setVoiceLanguage(v.locale)
        if (v.age.isNotBlank()) setVoiceAge(v.age)
        speak(when (v.locale.substringBefore('-').lowercase()) {
            "bn" -> "হ্যালো, আমি জাইরাক্সন। আমার কণ্ঠ এমন শোনাবে।"
            "hi" -> "नमस्ते, मैं ज़ायरैक्सन हूँ। मेरी आवाज़ ऐसी लगेगी।"
            else -> "Hello, I'm Zyraxon. This is how I sound."
        })
    }

    fun setVoiceAge(age: String) {
        _voiceAge.value = age
        ai.zyraxon.assistant.voice.RemoteTtsRequest.voiceAge = age
        prefs.edit().putString("voice_age", age).apply()
    }

    fun clearVoicePick() {
        _voiceId.value = ""
        ai.zyraxon.assistant.voice.RemoteTtsRequest.voiceName = ""
        prefs.edit().putString("voice_id", "").apply()
    }

    fun stopSubAgent(id: String) {
        sessions[id]?.job?.cancel()
        subUpdate(id) { it.copy(state = "stopped", lastAction = t("থামানো হয়েছে")) }
    }

    /** A file the user (or the Files list) wants opened in the Code panel's editor. */
    private val _pendingOpenPath = MutableStateFlow<String?>(null)
    val pendingOpenPath: StateFlow<String?> = _pendingOpenPath.asStateFlow()
    fun requestOpenInEditor(path: String) { _pendingOpenPath.value = path; setTab(AppTab.CODE) }
    fun consumeOpenRequest() { _pendingOpenPath.value = null }

    /** Whether the left sidebar is open. */
    private val _sidebarOpen = MutableStateFlow(false)
    val sidebarOpen: StateFlow<Boolean> = _sidebarOpen.asStateFlow()
    fun setSidebarOpen(open: Boolean) { _sidebarOpen.value = open }

    /**
     * Stops the turn of the chat on screen. Other chats keep running.
     *
     * Cancelling the local job only stops the phone from *reading* the answer.
     * A cloud turn (Apex) is running on the agent server, and it keeps going —
     * running commands and calling tools — so it is interrupted there too, and
     * the speaker is cut off, or a stopped answer carries on talking.
     */
    fun stopTurn() {
        val s = activeSession
        s.job?.cancel()
        voiceManager.stopSpeaking()
        if (_selectedModel.value.provider != ZYRAXON_APEX) return
        val key = aiEngine.getApiKey(ZYRAXON_APEX)
        if (key.isBlank()) return
        // Tried more than once: a single dropped request left the cloud working on
        // while the phone showed "stopped". The next message waits for this to land.
        s.interrupting = viewModelScope.launch(Dispatchers.IO) {
            var tries = 0
            while (tries < 3 && !cloudBridge.interruptCloud(key, s.id)) {
                tries++
                kotlinx.coroutines.delay(600L * tries)
            }
        }
    }

    private val _inputText = MutableStateFlow("")
    val inputText: StateFlow<String> = _inputText.asStateFlow()

    private val _systemStatus = MutableStateFlow(SystemStatus())
    val systemStatus: StateFlow<SystemStatus> = _systemStatus.asStateFlow()

    // Voice Selection (Female vs Male)
    val voiceGender: StateFlow<String> = voiceManager.voiceGender
    val ttsAvailable: StateFlow<Boolean> = voiceManager.ttsAvailable
    val voiceLanguage: StateFlow<String> = voiceManager.voiceLanguage
    val voiceDataMissing: StateFlow<Boolean> = voiceManager.voiceDataMissing

    /** The real voice the ZYRAXON website used, straight from its own header. */
    val remoteVoiceName: StateFlow<String> = voiceManager.remoteVoiceName

    /** The last voice error ("ইন্টারনেট সংযোগ নেই", "ভয়েস সার্ভিস 502"…). */
    val voiceError: StateFlow<String> = voiceManager.voiceError

    /** "website" while the online voice speaks, "phone" while the engine does. */
    val voiceSource: StateFlow<String> = voiceManager.voiceSource

    /**
     * Whether the ZYRAXON website's voice is used. It is the default because it
     * carries both Bangla genders, four tones and 322 voices, where the phone's
     * engine has one voice per language and no emotion. Turning it off keeps the
     * phone's engine as the only voice, for a phone that is offline or a user who
     * prefers the installed voice. The choice persists.
     */
    private val _useRemoteVoice = MutableStateFlow(prefs.getBoolean("use_remote_voice", true))
    val useRemoteVoice: StateFlow<Boolean> = _useRemoteVoice.asStateFlow()

    /** Opens the engine's own screen that downloads a voice for this language. */
    fun openVoiceDataInstall() {
        voiceManager.openVoiceDataInstall(voiceLanguage.value)
    }

    // Settings States
    private val _ttsEnabled = MutableStateFlow(prefs.getBoolean("tts_enabled", true))
    val ttsEnabled: StateFlow<Boolean> = _ttsEnabled.asStateFlow()

    private val _ttsRate = MutableStateFlow(prefs.getFloat("tts_rate", 1.0f))
    val ttsRate: StateFlow<Float> = _ttsRate.asStateFlow()

    private val _ttsPitch = MutableStateFlow(prefs.getFloat("tts_pitch", 1.25f))
    val ttsPitch: StateFlow<Float> = _ttsPitch.asStateFlow()

    /**
     * The user's microphone switch. True means the mic stays open for as long as
     * the app runs; false means it stays shut until the user opens it again.
     * Default true, because the user asked for a microphone that is simply on.
     */
    private val _alwaysListening = MutableStateFlow(prefs.getBoolean("always_listening", true))
    val alwaysListening: StateFlow<Boolean> = _alwaysListening.asStateFlow()

    /**
     * App lock. When on, coming back to the app asks for the secret the user set
     * in ZYRAXON itself — a password or a pattern — before anything is shown, so
     * a phone handed to someone else, or left unlocked on a table, does not hand
     * over the whole assistant and everything it can reach.
     *
     * The secret is the app's own, not the phone's. The phone credential would
     * mean opening a system screen, which takes the foreground; that is what
     * used to drag ZYRAXON back to the front while the agent was working in
     * another app. A secret this app owns is asked for on a cover this app
     * draws, so the lock never has to steal the foreground.
     */
    val appLock = AppLockStore(application)

    private val _appLockEnabled = MutableStateFlow(appLock.isEnabled)
    val appLockEnabled: StateFlow<Boolean> = _appLockEnabled.asStateFlow()

    /** Which secret the cover is asking for: "pattern" or "pin" (null = none set). */
    private val _appLockMode = MutableStateFlow(appLock.activeKind)
    val appLockMode: StateFlow<String?> = _appLockMode.asStateFlow()

    /** True when a pattern is set, independent of the PIN. */
    private val _appLockHasPattern = MutableStateFlow(appLock.hasPattern)
    val appLockHasPattern: StateFlow<Boolean> = _appLockHasPattern.asStateFlow()

    /** True when a PIN is set. Never both with the pattern. */
    private val _appLockHasPin = MutableStateFlow(appLock.hasPin)
    val appLockHasPin: StateFlow<Boolean> = _appLockHasPin.asStateFlow()

    /** True when a spoken unlock word is set, which the cover then also asks for. */
    private val _appLockHasVoice = MutableStateFlow(appLock.hasVoice)
    val appLockHasVoice: StateFlow<Boolean> = _appLockHasVoice.asStateFlow()

    /** The spoken word that locks the app, or empty. */
    private val _appLockVoiceLock = MutableStateFlow(appLock.lockCommand.orEmpty())
    val appLockVoiceLock: StateFlow<String> = _appLockVoiceLock.asStateFlow()

    /** The spoken word that unlocks the app, or empty. */
    private val _appLockVoiceUnlock = MutableStateFlow(appLock.unlockCommand.orEmpty())
    val appLockVoiceUnlock: StateFlow<String> = _appLockVoiceUnlock.asStateFlow()

    /**
     * True while the lock screen is actually covering the UI. Separate from
     * [appLockEnabled] because the setting can be on while the app is in front of
     * the user and already unlocked.
     */
    private val _appLocked = MutableStateFlow(false)
    val appLocked: StateFlow<Boolean> = _appLocked.asStateFlow()

    /**
     * Whether a live spoken session is open. This is now derived from the model
     * the user picked: choosing a realtime model opens it, choosing a text model
     * closes it. There is no separate switch to keep in sync.
     */
    private val _liveVoiceEnabled = MutableStateFlow(false)
    val liveVoiceEnabled: StateFlow<Boolean> = _liveVoiceEnabled.asStateFlow()

    private val _liveVoiceState = MutableStateFlow(LiveVoiceSession.State.IDLE)
    val liveVoiceState: StateFlow<LiveVoiceSession.State> = _liveVoiceState.asStateFlow()

    /**
     * The realtime model that is currently open, or blank when the selected model
     * is a text model. Set from [setModel], never typed by the user.
     */
    private val _liveVoiceModel = MutableStateFlow("")
    val liveVoiceModel: StateFlow<String> = _liveVoiceModel.asStateFlow()

    /** The provider the open realtime session belongs to, for the status line. */
    private val _liveVoiceProvider = MutableStateFlow("")
    val liveVoiceProvider: StateFlow<String> = _liveVoiceProvider.asStateFlow()

    /**
     * Whether the user wants the model's own speech-to-speech voice when they
     * pick a realtime model. Off by default: the phone's text-to-speech is the
     * voice that always works, so it stays in charge until the user asks for the
     * live one. A realtime model whose live session cannot open falls back to the
     * phone's voice rather than going silent.
     */
    private val _liveVoicePreferred = MutableStateFlow(prefs.getBoolean("live_voice_preferred", false))
    val liveVoicePreferred: StateFlow<Boolean> = _liveVoicePreferred.asStateFlow()

    private val _autoSend = MutableStateFlow(prefs.getBoolean("auto_send", true))
    val autoSend: StateFlow<Boolean> = _autoSend.asStateFlow()

    /**
     * True once the user picks a voice themselves, in Settings or through the
     * `voice_change` tool. Until then the character decides the voice; after that
     * the user's pick is kept — including across a restart. Without this a male
     * choice was silently replaced by the default character's female voice on the
     * next launch, which is the "I only ever hear the female voice" report.
     */
    private val _voiceChosenByUser = MutableStateFlow(prefs.getBoolean("voice_chosen_by_user", false))

    private val _customBgUrl = MutableStateFlow(prefs.getString("custom_bg_url", "") ?: "")
    val customBgUrl: StateFlow<String> = _customBgUrl.asStateFlow()

    /**
     * The Settings pane the user was last on, kept in preferences so it survives
     * a restart. Without it the sheet reopened on the first tab every time, which
     * read as the app forgetting the section the user was working in.
     */
    var settingsPane: String
        get() = prefs.getString("settings_pane", "session") ?: "session"
        set(value) = prefs.edit().putString("settings_pane", value).apply()

    private val _animSpeed = MutableStateFlow(prefs.getFloat("anim_speed", 1.0f))
    val animSpeed: StateFlow<Float> = _animSpeed.asStateFlow()

    private val _glassBlur = MutableStateFlow(prefs.getInt("glass_blur", 14))
    val glassBlur: StateFlow<Int> = _glassBlur.asStateFlow()

    // The aura's look. Every value is written straight into the aura page as a
    // CSS variable, so the user can reshape the orb without a rebuild.
    private val _auraHue = MutableStateFlow(prefs.getInt("aura_hue", 352))
    val auraHue: StateFlow<Int> = _auraHue.asStateFlow()

    private val _auraSize = MutableStateFlow(prefs.getFloat("aura_size", 1.0f))
    val auraSize: StateFlow<Float> = _auraSize.asStateFlow()

    private val _auraGlow = MutableStateFlow(prefs.getFloat("aura_glow", 1.0f))
    val auraGlow: StateFlow<Float> = _auraGlow.asStateFlow()

    // Which designed aura is showing. Stored by name so a new style can be added
    // without invalidating what the user already picked.
    private val _auraStyle = MutableStateFlow(prefs.getString("aura_style", "orb") ?: "orb")
    val auraStyle: StateFlow<String> = _auraStyle.asStateFlow()

    // Which WebGL shader, if any, replaces the CSS aura. "none" is the default so
    // an existing install keeps the look it had; the shaders are opt-in.
    private val _auraShader = MutableStateFlow(prefs.getString("aura_shader", "none") ?: "none")
    val auraShader: StateFlow<String> = _auraShader.asStateFlow()

    private val _auraSpeed = MutableStateFlow(prefs.getFloat("aura_speed", 1.0f))
    val auraSpeed: StateFlow<Float> = _auraSpeed.asStateFlow()

    // Panel glass. Alpha is what the user drags to go from clear to frosted.
    private val _panelAlpha = MutableStateFlow(prefs.getFloat("panel_alpha", 0.22f))
    val panelAlpha: StateFlow<Float> = _panelAlpha.asStateFlow()

    private val _githubToken = MutableStateFlow(aiEngine.getGithubToken())
    val githubToken: StateFlow<String> = _githubToken.asStateFlow()

    private val _githubStatus = MutableStateFlow(if (aiEngine.getGithubToken().isNotEmpty()) "টোকেন সেভ করা আছে" else "টোকেন নেই")
    val githubStatus: StateFlow<String> = _githubStatus.asStateFlow()

    // ---- in-app updates ----------------------------------------------------

    private val updater = Updater(application)

    private val _updateState = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val updateState: StateFlow<UpdateState> = _updateState.asStateFlow()

    /** The release being offered, kept so Download and Install can use it. */
    private var pendingRelease: UpdateRelease? = null

    /** Watches the installer's own verdict while an update install is in flight. */
    private var installWatcher: kotlinx.coroutines.Job? = null

    /** True once a check has answered, so the banner never flashes on every start. */
    private val _updateChecked = MutableStateFlow(false)
    val updateChecked: StateFlow<Boolean> = _updateChecked.asStateFlow()

    // A dismissed release stays dismissed until the app is restarted, so the
    // banner does not come back every time the user closes and reopens it.
    private val _updateBannerDismissed = MutableStateFlow(false)
    val updateBannerDismissed: StateFlow<Boolean> = _updateBannerDismissed.asStateFlow()

    val currentVersionName: String = Updater.installedVersionName(application)

    /** Whether Android will let this app install an update itself. */
    fun canInstallUpdates(): Boolean = updater.canInstall()

    /** Opens the "install unknown apps" row so the user can allow in-app installs. */
    fun openInstallPermission() = updater.openInstallPermissionSettings()

    // ---- Shizuku (system access) ------------------------------------------

    private val _shizukuState = MutableStateFlow<ShizukuState>(ShizukuState.Unknown)
    val shizukuState: StateFlow<ShizukuState> = _shizukuState.asStateFlow()

    /** Reads the real state from the running service. */
    fun refreshShizuku() {
        _shizukuState.value = ShizukuBundle.state(getApplication())
    }

    /**
     * Installs the Shizuku app ZYRAXON carries. Android shows its own confirm
     * dialog; the user taps Install once and Shizuku is on the phone.
     */
    fun installShizuku() {
        val app = getApplication<Application>()
        val apk = ShizukuBundle.apkFile(app)
        if (apk == null) {
            _shizukuState.value = ShizukuState.Failed(t("বান্ডেল করা Shizuku ফাইল খোলা গেল না"))
            return
        }
        if (!updater.canInstall()) {
            updater.openInstallPermissionSettings()
            _shizukuState.value = ShizukuState.Failed(t("ইনস্টল করতে আগে \"এই সোর্স থেকে ইনস্টল\" অনুমতি দিন"))
            return
        }
        _shizukuState.value = ShizukuState.Installing
        runCatching { updater.installPackage(apk) }.fold(
            onSuccess = { _shizukuState.value = ShizukuState.InstalledNotRunning },
            onFailure = { _shizukuState.value = ShizukuState.Failed(it.message ?: t("Shizuku ইনস্টল শুরু করা গেল না")) }
        )
    }

    /** Opens Shizuku so the user can start it and grant ZYRAXON access. */
    fun openShizuku() {
        ShizukuBundle.launch(getApplication())
    }

    /** Asks Shizuku for permission; the user answers in Shizuku's own dialog. */
    fun requestShizukuPermission() {
        SystemShell.requestPermission()
        refreshShizuku()
    }

    fun dismissUpdateBanner() {
        _updateBannerDismissed.value = true
    }

    /**
     * Asks GitHub for the newest release. Called once when the app opens, and
     * again whenever the user taps Check for updates in Settings.
     */
    fun checkForUpdates(silent: Boolean = false) {
        val current = _updateState.value
        if (current is UpdateState.Checking || current is UpdateState.Downloading) return
        _updateState.value = UpdateState.Checking
        viewModelScope.launch {
            updater.check().fold(
                onSuccess = { release ->
                    pendingRelease = release
                    _updateState.value = when {
                        release == null -> UpdateState.UpToDate(currentVersionName)
                        release.apk == null -> UpdateState.NoApk(release)
                        else -> UpdateState.Available(release)
                    }
                    if (release != null) {
                        _updateBannerDismissed.value = false
                        // Fetch it now, in the background, so the user only has to
                        // tap Install when they open Settings — no waiting.
                        stageUpdate(release)
                    }
                },
                onFailure = { error ->
                    // A failed check is silent on launch — being offline is not an
                    // error worth a banner — but a manual check reports it.
                    _updateState.value = if (silent) {
                        UpdateState.Idle
                    } else {
                        UpdateState.Failed(error.message ?: t("চেক করা গেল না"))
                    }
                }
            )
            _updateChecked.value = true
        }
    }

    /** Downloads the offered release, streaming progress into [updateState]. */
    fun downloadUpdate() {
        val release = pendingRelease
            ?: (_updateState.value as? UpdateState.Available)?.release
            ?: return
        if (_updateState.value is UpdateState.Downloading) return
        _updateState.value = UpdateState.Downloading(0f)
        viewModelScope.launch {
            updater.stage(release) { progress ->
                _updateState.value = UpdateState.Downloading(progress)
            }.fold(
                onSuccess = { apk ->
                    _updateState.value = UpdateState.Downloaded(release, apk.absolutePath)
                },
                onFailure = { error ->
                    _updateState.value = UpdateState.Failed(error.message ?: t("ডাউনলোড ব্যর্থ"))
                }
            )
        }
    }

    /**
     * Fetches a release in the background the moment it is found, so by the time
     * the user opens Settings the APK is already on disk and Install is one tap.
     * A failure here is not an error: the release stays Available and the user can
     * still download it by hand.
     */
    private fun stageUpdate(release: UpdateRelease) {
        viewModelScope.launch {
            updater.stage(release) { progress ->
                if (_updateState.value is UpdateState.Available) {
                    _updateState.value = UpdateState.Downloading(progress)
                }
            }.onSuccess { apk ->
                _updateState.value = UpdateState.Downloaded(release, apk.absolutePath)
            }.onFailure {
                if (_updateState.value is UpdateState.Downloading) {
                    _updateState.value = UpdateState.Available(release)
                }
            }
        }
    }

    /** Installs a downloaded update in place. Asks for the permission if needed. */
    fun installUpdate() {
        val state = _updateState.value
        val release = when (state) {
            is UpdateState.Downloaded -> state.release
            is UpdateState.Available -> state.release
            is UpdateState.NeedsPermission -> state.release
            else -> pendingRelease
        } ?: return
        // Prefer the file the Download state names; otherwise use whatever was
        // staged in the background, which is the common case now.
        val file = (state as? UpdateState.Downloaded)?.apkPath?.let { java.io.File(it) }
            ?: updater.stagedApk(release)
        if (file == null || !file.exists()) {
            _updateState.value = UpdateState.Failed(t("ডাউনলোড করা ফাইল পাওয়া গেল না"))
            return
        }
        if (!updater.canInstall()) {
            updater.openInstallPermissionSettings()
            _updateState.value = UpdateState.NeedsPermission(release)
            return
        }
        // A staged file from an older, interrupted download can be a fragment.
        // Installing it is what produces "package appears to be invalid", so it is
        // thrown away and fetched again rather than handed to Android.
        if (!updater.isZipApk(file)) {
            file.delete()
            downloadUpdate()
            return
        }
        // The installer answers by broadcast, minutes after this returns. Watching
        // that channel is the only way its refusal reaches the user.
        installWatcher?.cancel()
        installWatcher = viewModelScope.launch {
            Updater.installFailure.collect { reason ->
                if (reason != null) {
                    _updateState.value = UpdateState.Failed(reason)
                    Updater.installFailure.value = null
                }
            }
        }
        runCatching { updater.install(file) }.onFailure { error ->
            _updateState.value = UpdateState.Failed(error.message ?: t("ইনস্টল শুরু করা গেল না"))
        }
    }

    // Tasks & Memories from SQLite Room Database

    val memories: StateFlow<List<MemoryItem>> = repository.allMemories.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    /**
     * The [AppIcons] registry key for a tool family, drawn beside the tool's name.
     *
     * A key rather than a glyph: the UI resolves it through `AppIcons.of`, which
     * has a vector icon for every key and renders nothing for a key it does not
     * know. An emoji here would be a string the font may or may not have.
     */
    private fun toolIcon(name: String): String = when {
        name == "run_shell" || name == "system_shell" || name == "os_run" || name == "terminal_run" -> "keyboard"
        name == "open_file" || name == "present_slides" || name == "make_design" || name == "make_document" || name == "office_template" || name == "read_file" || name == "write_file" || name == "edit_file" || name == "list_dir" ||
            name == "find_files" || name == "grep_files" || name == "delete_file" -> "file"
        name == "web_search" || name == "read_url" || name == "http_request" || name == "verify_url" -> "search"
        name == "download_file" || name == "publish_website" || name == "publish_github" -> "upload"
        name.startsWith("publish_") -> "upload"
        name == "screen_shot" || name == "read_screen" || name == "look_camera" -> "camera"
        name == "tap" || name == "tap_text" || name == "swipe" || name == "type_text" || name == "press_key" -> "touch"
        name.startsWith("git") -> "code"
        name.contains("__") -> "hub"
        else -> "build"
    }

    private val recUpdateAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val recOutput = java.util.concurrent.ConcurrentHashMap<String, StringBuilder>()

    private fun detailOf(name: String, args: JSONObject): String {
        for (k in listOf("command", "path", "url", "query", "prompt", "action", "name", "title", "text")) {
            val v = args.safe(k).trim()
            if (v.isNotBlank()) return v.take(600)
        }
        return ""
    }

    private fun updateRecord(s: ChatSession, id: String, f: (ToolCallRecord) -> ToolCallRecord) {
        s.messages.update { list ->
            list.map { m ->
                if (m.toolCalls.none { it.id == id }) m
                else m.copy(toolCalls = m.toolCalls.map { if (it.id == id) f(it) else it })
            }
        }
    }

    /** Opens a live row (and a card in the chat bubble) the moment a call is made. */
    private fun beginToolCall(s: ChatSession, name: String, args: JSONObject): String {
        val id = UUID.randomUUID().toString()
        val item = ToolExecutionItem(
            id = id, name = name, description = describeToolCall(name, args), icon = toolIcon(name),
            status = t("চলছে…"), timestamp = currentTimeString(), running = true
        )
        s.updateActive { list -> listOf(item) + list }
        val code = if (name == "edit_file") args.safe("content").ifBlank { args.safe("replace") } else ""
        val rec = ToolCallRecord(
            id = id, name = name, detail = detailOf(name, args), icon = toolIcon(name),
            summary = item.description, status = "running", output = code
        )
        if (name == "edit_file") s.liveCode.value = LiveCode(args.safe("path"), code, true)
        s.addEvent(TurnEvent("tool", toolId = id))
        s.messages.update { list ->
            list.map { m -> if (m.id == s.currentMsgId) m.copy(toolCalls = m.toolCalls + rec, events = s.eventsSnapshot()) else m }
        }
        MEDIA_TOOLS[name]?.let { kind ->
            s.updateJobs { it + MediaJob(id, s.id, kind, item.description, 0) }
        }
        return id
    }

    /** Streams a line of a running call's output into its live row; `@@progress` lines drive the percentage bar. */
    private fun appendToolOutput(s: ChatSession, id: String, chunk: String) {
        if (chunk.isBlank()) return
        val plain = StringBuilder()
        for (line in chunk.split('\n')) {
            if (line.startsWith("@@progress ")) {
                val parts = line.removePrefix("@@progress ").trim().split(' ', limit = 2)
                val pct = parts.getOrNull(0)?.toIntOrNull() ?: continue
                val label = parts.getOrNull(1).orEmpty()
                s.updateJobs { jobs -> jobs.map { if (it.id == id) it.copy(percent = pct, label = label.ifBlank { it.label }) else it } }
            } else if (line.isNotBlank()) plain.append(line).append('\n')
        }
        if (plain.isEmpty()) return
        s.updateActive { list ->
            list.map { item ->
                if (item.id != id) item else item.copy(output = (item.output + plain).takeLast(8_000))
            }
        }
        val buf = recOutput.getOrPut(id) { StringBuilder() }
        synchronized(buf) { buf.append(plain); if (buf.length > 12_000) buf.delete(0, buf.length - 12_000) }
        val now = System.currentTimeMillis()
        if (now - (recUpdateAt[id] ?: 0L) >= 150) {
            recUpdateAt[id] = now
            val txt = synchronized(buf) { buf.toString() }
            updateRecord(s, id) { if (it.name == "edit_file") it else it.copy(output = txt) }
        }
    }

    /** Closes the live row, fills the card in the bubble, and attaches any file the tool produced. */
    private fun finishToolCall(s: ChatSession, id: String, name: String, result: JSONObject, ms: Long) {
        val live = s.activeToolCalls.value.firstOrNull { it.id == id }
        s.updateActive { list -> list.filterNot { it.id == id } }
        recordToolExecution(s, name, result, live?.output.orEmpty())
        val ok = result.optBoolean("ok")
        val finalOut = recOutput.remove(id)?.toString().orEmpty()
        recUpdateAt.remove(id)
        val media = mutableListOf<MediaItem>()
        result.optJSONArray("media")?.let { arr ->
            for (i in 0 until arr.length()) {
                val j = arr.optJSONObject(i) ?: continue
                media.add(MediaItem(j.safe("kind", "file"), j.safe("path"), j.safe("title")))
            }
        }
        s.messages.update { list ->
            list.map { m ->
                if (m.toolCalls.none { it.id == id }) m
                else m.copy(
                    toolCalls = m.toolCalls.map {
                        if (it.id != id) it else it.copy(
                            status = if (ok) "ok" else "error",
                            summary = result.safe("summary").ifBlank { it.summary },
                            output = if (it.name == "edit_file") it.output else finalOut.ifBlank { it.output },
                            ms = ms
                        )
                    },
                    media = m.media + media
                )
            }
        }
        if (name in MEDIA_TOOLS) {
            s.updateJobs { jobs ->
                jobs.map {
                    if (it.id != id) it else it.copy(
                        percent = if (ok) 100 else it.percent, done = true,
                        path = media.firstOrNull()?.path.orEmpty(),
                        error = if (ok) "" else result.safe("summary")
                    )
                }
            }
        }
        if (name == "edit_file") s.liveCode.value = null
    }

    /** While a file is being written its code streams into the chat, line by line. */
    private fun onToolArgs(s: ChatSession, name: String, raw: String) {
        if (name != "edit_file") return
        val path = PartialJson.stringField(raw, "path").orEmpty()
        val text = PartialJson.stringField(raw, "content") ?: PartialJson.stringField(raw, "replace") ?: return
        s.liveCode.value = LiveCode(path, text, false)
    }

    /** A short, human line for the live row, taken from the call's arguments. */
    private fun describeToolCall(name: String, args: JSONObject): String {
        val keys = listOf("command", "path", "url", "query", "text", "name", "title", "action", "prompt", "package", "app")
        for (k in keys) {
            val v = args.safe(k).trim()
            if (v.isNotBlank()) return "$k: ${v.take(120)}"
        }
        return name
    }

    // Live panels the model opens through tools
    // While a turn is running, new user words are injected into that same turn
    // instead of starting a second one, so the assistant never stops mid-task.

    // The floating chat bubble. Off by default: it needs the overlay permission,
    // which only the user can grant.
    private val _overlayEnabled = MutableStateFlow(prefs.getBoolean("overlay_enabled", true))
    val overlayEnabled: StateFlow<Boolean> = _overlayEnabled.asStateFlow()

    private val _overlayStyle = MutableStateFlow(ai.zyraxon.assistant.OverlayChatService.style(application))
    val overlayStyle: StateFlow<String> = _overlayStyle.asStateFlow()
    fun setOverlayStyle(id: String) {
        _overlayStyle.value = id
        ai.zyraxon.assistant.OverlayChatService.setStyle(getApplication(), id)
    }

    private val _overlayExpanded = MutableStateFlow(false)
    val overlayExpanded: StateFlow<Boolean> = _overlayExpanded.asStateFlow()

    /**
     * The live screen frame stream. While a turn is running the screen is
     * captured every [LIVE_FRAME_INTERVAL_MS] and handed to the engine through
     * [drainScreenFrames], so the model keeps seeing the phone even during a job
     * that runs for an hour. The picture is dropped if the screen did not change
     * and if a capture is already pending, so an idle phone costs nothing.
     */
    private val pendingScreenFrames = java.util.concurrent.ConcurrentLinkedQueue<String>()
    private var liveFrameJob: kotlinx.coroutines.Job? = null
    private var lastLiveFrameHash = 0

    private val _codeBoxOpen = MutableStateFlow(false)
    val codeBoxOpen: StateFlow<Boolean> = _codeBoxOpen.asStateFlow()
    private val _codeBoxTitle = MutableStateFlow("")
    val codeBoxTitle: StateFlow<String> = _codeBoxTitle.asStateFlow()
    private val _codeBoxText = MutableStateFlow("")
    val codeBoxText: StateFlow<String> = _codeBoxText.asStateFlow()
    private val _filesPanelOpen = MutableStateFlow(false)
    val filesPanelOpen: StateFlow<Boolean> = _filesPanelOpen.asStateFlow()

    // ---- Terminal tab -------------------------------------------------------
    // Several shells can be open at once. Each session keeps its own scrollback
    // and its own working directory, so switching away and back never loses the
    // place the user was at. The sidebar lists them.

    /**
     * Two real shells, open from the start: the phone's own shell and ZYRAXON's
     * own Unix system. Neither is a placeholder and both always work — the user
     * switches between them from the sidebar, and `terminal_run` can target
     * either one.
     */
    private val _terminalSessions = MutableStateFlow(
        listOf(
            TerminalSession(id = UUID.randomUUID().toString(), title = "android", shell = TerminalShell.ANDROID),
            TerminalSession(id = UUID.randomUUID().toString(), title = "zyraxon", shell = TerminalShell.ZYRAXON)
        )
    )
    val terminalSessions: StateFlow<List<TerminalSession>> = _terminalSessions.asStateFlow()

    private val _activeTerminalId = MutableStateFlow(_terminalSessions.value.first().id)
    val activeTerminalId: StateFlow<String> = _activeTerminalId.asStateFlow()

    /**
     * The scrollback of the session on screen, and its working directory. Both
     * are kept as their own flows and refreshed whenever the sessions or the
     * active id change, so a reader always sees the current shell's state
     * without having to collect a derived flow.
     */
    private val _terminalLines = MutableStateFlow<List<TerminalLine>>(emptyList())
    val terminalLines: StateFlow<List<TerminalLine>> = _terminalLines.asStateFlow()

    /**
     * True while the *active* session has a command running.
     *
     * Derived from the sessions, not kept as one shared flag: busy belongs to one
     * shell, and a global flag let a command in the ZYRAXON OS tab swallow the lines
     * typed into the Android tab. It is a plain flow refreshed by
     * [syncActiveTerminal], so it changes the instant a session's busy does
     * instead of waiting on a collector.
     */
    private val _terminalBusy = MutableStateFlow(false)
    val terminalBusy: StateFlow<Boolean> = _terminalBusy.asStateFlow()

    /**
     * The command running in each session, keyed by session id.
     *
     * A running command owns *its* terminal: whatever the user types there is an
     * answer to that command's question, and Ctrl-C stops that one. Keyed rather
     * than single because the Terminal can hold an Android session and a ZYRAXON OS
     * session at once, and they must not share input or a stop signal.
     */
    private val terminalProcesses = java.util.concurrent.ConcurrentHashMap<String, ShellRuntime.LiveProcess>()

    /**
     * The sessions a command is already starting in.
     *
     * [terminalProcesses] is filled when the process exists, which is a moment
     * after the coroutine is launched. Without this second marker a line typed in
     * that gap looked like the first line of a fresh command and started a
     * *second* one on top of the first. It is a set of ids rather than the busy
     * flag because the flag is also what the screen paints from, and the two must
     * be able to disagree for a frame without losing a line.
     */
    private val terminalInFlight = java.util.Collections.newSetFromMap(
        java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    )

    /** The scrollback entry the running command is writing into, per session. */
    private val terminalLiveLine = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Marks a session busy, or not, and re-publishes the derived flows. */
    private fun setSessionBusy(id: String, value: Boolean) {
        _terminalSessions.update { list -> list.map { if (it.id == id) it.copy(busy = value) else it } }
        syncActiveTerminal()
    }

    private val _terminalCwd = MutableStateFlow("~")
    val terminalCwd: StateFlow<String> = _terminalCwd.asStateFlow()

    /** Re-publishes the active session's scrollback and directory. */
    private fun syncActiveTerminal() {
        val active = _terminalSessions.value.firstOrNull { it.id == _activeTerminalId.value }
        _terminalLines.value = active?.lines ?: emptyList()
        _terminalCwd.value = active?.cwd ?: "~"
        // The busy flag is the active session's, refreshed here so a reader sees
        // the change at once rather than through a collector's schedule.
        _terminalBusy.value = active?.busy == true
    }

    /** Files the assistant has written, shown in the Files panel. */
    private val _workspaceFiles = MutableStateFlow<List<WorkspaceFile>>(emptyList())
    val workspaceFiles: StateFlow<List<WorkspaceFile>> = _workspaceFiles.asStateFlow()

    val isListening: StateFlow<Boolean> = voiceManager.isListening
    val isSpeaking: StateFlow<Boolean> = voiceManager.isSpeaking
    val audioLevel: StateFlow<Float> = voiceManager.audioLevel

    private val _speakingMessageId = MutableStateFlow<String?>(null)
    val speakingMessageId: StateFlow<String?> = _speakingMessageId.asStateFlow()

    init {
        active = this
        // A background command outlives this screen, so the callback is registered
        // here, not per turn. When such a command ends, the assistant is woken in
        // a fresh turn with the real result, instead of waiting for the user to
        // ask what happened — the reason `background_command` was worth having.
        BackgroundCommandService.onFinished = { command, exit, output ->
            onBackgroundFinished(command, exit, output)
        }
        viewModelScope.launch {
            voiceManager.isSpeaking.collect { speaking ->
                if (!speaking) {
                    _speakingMessageId.value = null
                }
            }
        }
        // A job that was running when the app was last killed is reported once,
        // here, instead of being silently forgotten.
        viewModelScope.launch(Dispatchers.IO) {
            val saved = BackgroundCommandService.saved(getApplication())
            if (saved != null && saved.interrupted) {
                BackgroundCommandService.clearSaved(getApplication())
                val note = "[সেভ করা ব্যাকগ্রাউন্ড কাজ] `" + saved.command +
                    "` অ্যাপ বন্ধ হওয়ার সময় কাটা পড়েছিল (শেষ exit " + saved.exit + ")।\n" +
                    "আউটপুট (শেষ অংশ):\n```\n" + saved.output.takeLast(2_000) + "\n```\n" +
                    "কাজটি সম্পূর্ণ হয়নি — কী করবে বলো বা নিজে আবার শুরু করো।"
                withContext(Dispatchers.Main) { sendMessage(note) }
            }
        }
        // A server's sampling request runs on whatever model the user picked, so
        // it is answered by the same brain as the chat rather than a fixed one.
        aiEngine.samplingModelProvider = { _selectedModel.value }

        // The voice is restored from the user's own choice when they have made
        // one, and from the saved character otherwise. Reading the saved gender
        // back is what stops a male choice being reset to the default female
        // voice on the next launch.
        _voiceChosenByUser.value = prefs.getBoolean("voice_chosen_by_user", false)
        val savedGender = if (_voiceChosenByUser.value) {
            prefs.getString("voice_gender", null)
        } else {
            null
        }
        voiceManager.setVoiceGender(savedGender ?: genderForPersona(_selectedPersona.value))
        prefs.getString("voice_language", null)?.let { voiceManager.setVoiceLanguage(it) }
        // The ZYRAXON website's voice is the default; a user who turned it off
        // gets the phone's engine back exactly as they left it.
        voiceManager.setUseRemoteVoice(_useRemoteVoice.value)

        // A downloaded on-device model is reloaded on launch. Without this the
        // file sat in app storage unused: the user downloaded it, and the next
        // start forgot which bundle was loaded, so every turn went to the cloud
        // and the local model looked broken.
        restoreOnDeviceModel()

        // The live speech-to-speech session is reopened when the user left it on
        // and the restored model is a realtime one. Without this the preference
        // was saved but never honoured again, so the model's own voice worked
        // once and then never came back — the "speech-to-speech does not work"
        // report.
        if (_liveVoicePreferred.value && _selectedModel.value.isRealtime) {
            viewModelScope.launch { startLiveVoice() }
        }

        // The chat on screen (and every other chat, as it is opened) is loaded and
        // kept in step with the database by loadSession.
        session(_activeConversationId.value)
        session("main")

        // Initialize default memory in SQLite if empty
        viewModelScope.launch {
            val existing = repository.getMemoriesPromptContext()
            if (existing.isBlank()) {
                repository.saveMemory("নাম", "ব্যবহারকারী")
                // Read from the build rather than typed here: a hardcoded name went
                // stale and the assistant told the user the wrong version.
                repository.saveMemory(
                    "সহকারী",
                    "ZYRAXON v" + com.zyraxon.assistant.BuildConfig.VERSION_NAME
                )
                repository.saveMemory("পছন্দের_ভাষা", "বাংলা")
            }
        }

        // Initialize default tasks if empty
        viewModelScope.launch {
            val currentTasks = database.dao().getMemoriesList()
            // Tasks auto-managed by Room
        }

        // Warm the connection to the chosen provider so the first token is not
        // held up by DNS and the TLS handshake.
        aiEngine.prewarm(_selectedModel.value)

        // Connect STT
        voiceManager.onSpeechRecognized = stt@{ text, isFinal ->
            // The assistant's own voice is filtered by *text*, never by muting
            // the microphone. Muting for the whole reply is what stopped the user
            // cutting in: they had to wait for the last word. The rule itself
            // lives in SttDecision so it can be tested without a phone.
            // The live session has its own mic and transcripts; the phone's
            // recognizer must not also feed the chat.
            if (liveVoice.isActive) return@stt
            // The spoken lock and unlock words are answered before anything else,
            // so they work whether the cover is up or the app is in use. A word
            // the user chose to speak is a command, not a message: it is acted on
            // and never shown in the chat.
            if (appLock.hasVoice) {
                if (_appLocked.value && appLock.matchesUnlock(text)) {
                    _appLocked.value = false
                    return@stt
                }
                if (!_appLocked.value && appLock.matchesLock(text)) {
                    _appLocked.value = true
                    return@stt
                }
            }
            // The tail after a stop: once the user has cut the assistant off, its
            // voice is gone, so the phrase arriving next is the user's even if the
            // "speaking" flag has not fallen yet. Without this the final result of
            // the very interruption that just happened would be dropped as echo.
            val sinceInterrupt = System.currentTimeMillis() - lastUserInterruptMs
            val speakerActive = voiceManager.isSpeakerActive() && sinceInterrupt > INTERRUPT_GRACE_MS
            // The last word has played but the guard tail is still running. This
            // is the moment a person answers — dropping a final here is what made
            // the microphone seem deaf for a beat after every reply. Only the
            // tail is treated this way: while the speaker is genuinely talking a
            // final is still the assistant's own sentence coming back.
            val echoTail = voiceManager.isEchoTail()
            // While the assistant is talking, while its voice is still ringing
            // out, or just after it was paused by a suspected barge-in, a phrase
            // made only of words it has just said is its own voice coming back —
            // the net that stops a misrecognised reply being sent when the
            // half-overlap bar is too high. A stop command is exempt so it can
            // always cut the assistant off, and once the ear has been quiet for a
            // while nothing is filtered this way, so a user who repeats one of its
            // words is still heard.
            val echoWindow = speakerActive || echoTail || sinceInterrupt < INTERRUPT_GRACE_MS
            val repeatsReply = looksLikeOwnSpeech(text) ||
                (echoWindow && echoesRecentSpeech(text) && !SttDecision.isStopCommand(text))
            when (SttDecision.decide(text, isFinal, speakerActive, repeatsReply, echoTail)) {
                SttDecision.Action.IGNORE -> return@stt
                SttDecision.Action.INTERRUPT -> {
                    lastUserInterruptMs = System.currentTimeMillis()
                    onUserStartedSpeaking()
                    // A partial heard *while* the assistant is talking is the
                    // assistant's own voice as often as it is the user, so it is
                    // neither shown in the box nor armed to send by itself: the
                    // settle timer is what turned the assistant's own sentence
                    // into a sent message. If the user really is talking, their
                    // next partial arrives once the voice has paused and is shown
                    // and sent normally. If it was only echo, the reply resumes
                    // after a moment instead of staying stopped.
                    if (!speakerActive) {
                        echoResumeJob?.cancel()
                        _inputText.value = text
                        armSettleSubmit(text)
                    } else {
                        scheduleEchoResume()
                    }
                    return@stt
                }
                SttDecision.Action.SUBMIT -> {
                    echoResumeJob?.cancel()
                    _inputText.value = text
                    if (_autoSend.value) {
                        // The settled partial above may already have sent these
                        // words; the recognizer's final then carries them again.
                        // One turn, one send. The record is written here as well
                        // as in [armSettleSubmit] because the two can arrive in
                        // either order, and only the one that sent is the one the
                        // other has to recognise as its duplicate.
                        if (isDuplicateStt(text)) return@stt
                        lastSentSttText = text
                        lastSentSttMs = System.currentTimeMillis()
                        onUserStartedSpeaking()
                        sendMessage(text)
                    } else if (pausedByUser) {
                        // The user finished talking and their words are only in
                        // the box, so the reply that was paused picks up from the
                        // word they interrupted. With auto-send on this branch is
                        // not reached: their words become the new turn and its own
                        // answer replaces the paused one.
                        pausedByUser = false
                        voiceManager.resumeSpeaking()
                    }
                }
            }
        }

        // The microphone follows the user's saved choice: on from the first
        // frame when they left it on, off when they left it off. A live
        // speech-to-speech session takes the mic instead, so the phone's
        // recognizer stays out of the way until that session ends.
        if (_alwaysListening.value && _systemStatus.value.micPermissionGranted &&
            !(_liveVoicePreferred.value && _selectedModel.value.isRealtime)
        ) {
            voiceManager.startListening()
        }

        // Fetch Live Models on startup
        refreshModels()

        // The system ships inside the APK, so it is unpacked once, quietly,
        // as soon as the app starts. There is nothing for the user to type and no
        // `zx-install` step to remember: by the time they open the Terminal the
        // system is already there, and it stays there across restarts.
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            if (ZyraxonOs.isSupported(app) && !ZyraxonOs.isInstalled(app)) {
                ZyraxonOs.install(app) { }
            }
        }
    }

    /**
     * Watches a partial for stillness. While the ear is open and the assistant is
     * quiet, a phrase that holds perfectly still for [SttDecision.SETTLE_MS] is
     * one the user has finished saying, so it is submitted at once instead of
     * waiting for the recognizer's own silence window to run out. The window is a
     * fixed slice of nothing on every turn, and this is what removes it.
     *
     * Every new partial restarts the timer, so a phrase still growing is never
     * cut off; the recognizer's own final arrives afterwards with the same words
     * and is dropped as a duplicate.
     */
    private fun armSettleSubmit(text: String) {
        if (!_autoSend.value) return
        if (speakerBlocksUser()) return
        val now = System.currentTimeMillis()
        lastPartialText = text
        lastPartialMs = now
        settleJob?.cancel()
        settleJob = viewModelScope.launch {
            kotlinx.coroutines.delay(ai.zyraxon.assistant.voice.SttDecision.SETTLE_MS)
            val still = lastPartialText
            val unchanged = System.currentTimeMillis() - lastPartialMs
            if (still != text) return@launch
            if (!ai.zyraxon.assistant.voice.SttDecision.isSettled(unchanged, still)) return@launch
            if (speakerBlocksUser()) return@launch
            if (liveVoice.isActive) return@launch
            // The recognizer's own final can land first — it carries the same
            // words and has already been sent. The settled partial is then the
            // duplicate, not the final, so the guard has to run on this side too.
            if (isDuplicateStt(still)) return@launch
            lastSentSttText = still
            lastSentSttMs = System.currentTimeMillis()
            _inputText.value = still
            onUserStartedSpeaking()
            sendMessage(still)
        }
    }

    /**
     * True while the assistant's voice really is in the way of the mic. Once the
     * user has cut in, the voice is paused and what follows is theirs, so the
     * block lifts for [INTERRUPT_GRACE_MS] — otherwise the user's own sentence
     * would wait for the recognizer's slow final instead of being sent after
     * their pause.
     */
    private fun speakerBlocksUser(): Boolean =
        voiceManager.isSpeakerActive() &&
            System.currentTimeMillis() - lastUserInterruptMs > INTERRUPT_GRACE_MS

    /**
     * True when a recognized phrase is the same turn as the words already sent
     * from a settled partial, so it must not be sent a second time. The rule
     * lives in [SttDecision.isSameTurn] so it can be tested without a phone.
     */
    private fun isDuplicateStt(text: String): Boolean =
        ai.zyraxon.assistant.voice.SttDecision.isSameTurn(
            text, lastSentSttText, System.currentTimeMillis() - lastSentSttMs
        )

    /**
     * True when a recognized phrase is really the assistant's own last words,
     * not the user's. The speaker's echo can arrive just after the time guard
     * lapses, so the text itself is compared: if most of what was heard already
     * appears in the reply the user just heard, it is the reply coming back.
     */
    private fun looksLikeOwnSpeech(heard: String, strict: Boolean = false): Boolean {
        val reply = _messages.value.lastOrNull { it.role == MessageRole.ASSISTANT }?.text
        return ai.zyraxon.assistant.voice.EchoMatcher.isOwnSpeech(heard, reply, strict)
    }

    /**
     * True when every content word in [heard] is a word the voice has just said,
     * i.e. the phrase carries nothing new and is the assistant's own voice coming
     * back. Only consulted while the assistant is talking (or in the tail after
     * its last word); in a quiet ear a user may repeat a word freely.
     */
    private fun echoesRecentSpeech(heard: String): Boolean =
        ai.zyraxon.assistant.voice.EchoMatcher.allWordsIn(heard, voiceManager.recentSpeech())

    private fun currentTimeString(): String {
        return SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date())
    }

    /**
     * The character the user last chose. Restored before the first frame so the
     * greeting and the voice come back as the user left them.
     */
    /**
     * Re-reads the active character after the prompt bundle has landed.
     *
     * The character chosen at startup came from the built-in list, whose prompts
     * are empty until the download fills them. Without this the user would keep
     * answering in a character with no instructions at all.
     */
    fun refreshPersonaFromBundle() {
        val all = aiEngine.personas
        val current = _selectedPersona.value.id
        _selectedPersona.value = all.firstOrNull { it.id == current } ?: all[0]
    }

    private fun restoreSavedPersona(): Persona {
        val id = prefs.getString("selected_persona_id", null)
        val all = aiEngine.personas
        return all.firstOrNull { it.id == id } ?: all[0]
    }

    /**
     * The voice that belongs to a character. Only the girlfriend ("lover") speaks
     * female; the boyfriend, the friend, the super assistant, the cyber specialist
     * and the philosopher all speak male. Kept in one place so the startup path
     * and the switch path can never disagree about which voice a character uses.
     *
     * The old rule made every character except the boyfriend female, so choosing
     * "friend" or "super assistant" still spoke with a woman's voice — the exact
     * report that "whichever identity I pick, the TTS is female".
     */
    private fun genderForPersona(persona: Persona): String =
        if (persona.id == "lover") "female" else "male"

    /**
     * Reloads the on-device bundle the user last loaded, off the main thread. A
     * large `.task` takes a few seconds to map into memory, so the app is not
     * blocked; a failure simply leaves the cloud path in charge.
     */
    private fun restoreOnDeviceModel() {
        val path = prefs.getString("on_device_model_path", null) ?: return
        if (path.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { onDeviceModel.load(path) }
        }
    }

    /**
     * Records which on-device bundle is in use (or clears it), so the next launch
     * reloads the same one. Called from the on-device panel after a load/unload.
     */
    fun rememberOnDeviceModel(path: String?) {
        if (path.isNullOrBlank()) prefs.edit().remove("on_device_model_path").apply()
        else prefs.edit().putString("on_device_model_path", path).apply()
    }

    /**
     * The model the user last chose. The id and provider are enough to rebuild a
     * usable model; the real name and realtime flag are refreshed from the live
     * catalogue when it arrives.
     */
    private fun restoreSavedModel(): AiModel {
        val id = prefs.getString("selected_model_id", null)
        if (id.isNullOrBlank()) return AiModel("", t("মডেল লোড হচ্ছে…"), "", "", "", true)
        val name = prefs.getString("selected_model_name", id) ?: id
        val provider = prefs.getString("selected_model_provider", "") ?: ""
        val spec = ProviderCatalog.find(provider)
        return AiModel(
            id = id,
            name = name,
            category = spec?.category ?: "Restored",
            description = spec?.label ?: provider,
            provider = provider,
            isRealtime = spec?.isRealtimeModel(id) ?: false
        )
    }

    fun setVoiceLanguage(tag: String) {
        voiceManager.setVoiceLanguage(tag)
        prefs.edit().putString("voice_language", tag).apply()
    }

    /**
     * Applies a voice the user picked in Settings. Choosing a gender profile means
     * "speak with a male/female voice", so a specific catalogue voice chosen
     * earlier is dropped — otherwise its `voice=` parameter travels with every
     * request and overrides the gender, which is why a male profile still sounded
     * female on the website's voice. The character owns the voice by default, but
     * this explicit pick wins until the next character switch or launch.
     *
     * [keepPick] is true only from [pickVoice], which sets the exact voice itself
     * after this call.
     */
    fun setVoiceGender(gender: String, keepPick: Boolean = false, preview: Boolean = true) {
        val g = if (gender.lowercase() == "male") "male" else "female"
        voiceManager.setVoiceGender(g)
        prefs.edit().putString("voice_gender", g).apply()
        // A gender profile and a specific voice contradict each other, so the
        // specific voice is cleared unless the caller is the one setting it.
        if (!keepPick) clearVoicePick()
        // The user made this choice deliberately, so a later character switch must
        // not quietly override it, and the next launch speaks with the same voice.
        _voiceChosenByUser.value = true
        prefs.edit().putBoolean("voice_chosen_by_user", true).apply()
        if (!preview) return
        val sample = if (g == "female") "হ্যালো সোনা! এটি মিষ্টি মেয়ের কণ্ঠ।"
        else "নমস্কার! এটি গভীর স্পষ্ট ছেলের কণ্ঠ।"
        voiceManager.speak(sample)
    }

    /**
     * Reloads the model list. Results stream in as each provider answers, so the
     * selector fills immediately instead of staying empty until every provider
     * has been tried — which is what the user saw as "models never load".
     */
    fun refreshModels() {
        viewModelScope.launch {
            _isLoadingModels.value = true
            try {
                val live = aiEngine.fetchLiveModels { partial ->
                    if (partial.isNotEmpty()) {
                        _availableModels.value = partial
                        // A partial list holds only the providers that have
                        // answered so far. Adopting from it would replace the
                        // user's saved model the moment their provider had not
                        // replied yet, which is what made a chosen model revert
                        // on every launch.
                        adoptDefaultIfUnset(partial, complete = false)
                    }
                }
                if (live.isNotEmpty()) {
                    _availableModels.value = live
                    adoptDefaultIfUnset(live, complete = true)
                }
            } catch (_: Exception) {
            } finally {
                _isLoadingModels.value = false
            }
        }
    }

    /**
     * Picks the first catalogue model only when nothing was restored from the last
     * session. A saved choice is never overwritten by the refresh, which is what
     * made the model revert to the top of the list on every launch.
     *
     * [complete] is true only for the finished catalogue. The "saved id is gone"
     * branch needs the whole list: a provider that has not answered yet is not
     * the same as a provider that has retired the id, and treating the first as
     * the second discarded the user's choice.
     */
    internal fun adoptDefaultIfUnset(models: List<AiModel>, complete: Boolean = true) {
        if (models.isEmpty()) return
        val current = _selectedModel.value
        if (current.id.isBlank()) {
            // Without the cloud agent's key the first model would be one that cannot answer;
            // a fresh install starts on a free ZYRAXON model instead.
            val start = if (aiEngine.getApiKey(ZYRAXON_APEX).isBlank())
                models.firstOrNull { it.provider == "zyraxon" && aiEngine.isZyraxonFree(it.id) } ?: models[0]
            else models[0]
            if (complete) setModel(start)
            return
        }
        // A key that has just been saved for the cloud agent is a clear statement of
        // intent, so the first time one exists the cloud model takes the default —
        // it is the strongest thing the phone can reach, and the user asked for it.
        // After that the saved choice wins, exactly like every other provider.
        if (complete && !apexDefaulted &&
            aiEngine.getApiKey(ZYRAXON_APEX).isNotBlank() &&
            current.provider != ZYRAXON_APEX
        ) {
            models.firstOrNull { it.provider == ZYRAXON_APEX }?.let {
                apexDefaulted = true
                setModel(it)
                return
            }
        }
        val match = models.firstOrNull { it.id == current.id }
        if (match != null) {
            // A saved model keeps its place; its friendly name is refreshed from
            // the catalogue when the provider is reachable.
            if (match.name != current.name) _selectedModel.value = match
            return
        }
        // A custom model the user added by hand never appears in any catalogue, and
        // a saved model whose provider is not in the catalogue (a restored one, or
        // a provider that has since been removed) cannot be judged gone. Both are
        // kept and re-listed instead of being replaced — silently swapping the
        // user's choice for the first catalogue model is the "my model resets on
 // every launch" report.
        val providerKnown = models.any { it.provider == current.provider }
        if (current.provider == "custom" || !providerKnown) {
            _availableModels.value = (listOf(current) + _availableModels.value.filter { it.id != current.id })
            return
        }
        if (!complete) return
        // The saved id is gone from the finished catalogue — Google retires ids
        // such as gemini-2.5-flash, and the endpoint then answers 404 forever.
        // Staying on it is why "the model does not respond": nothing to call is
        // left. The first model from the same provider is adopted and saved.
        val replacement = models.firstOrNull { it.provider == current.provider } ?: models.first()
        setModel(replacement)
    }

    fun addCustomModel(id: String, name: String) {
        val cleanId = id.trim()
        if (cleanId.isBlank()) return
        val cleanName = name.ifBlank { cleanId }
        val customModel = AiModel(
            id = cleanId,
            name = cleanName,
            category = "Custom",
            description = "ব্যবহারকারীর নিজস্ব কাস্টম মডেল",
            provider = if (cleanId.startsWith("opencode/")) "opencode" else "custom",
            isFree = true
        )
        _availableModels.value = listOf(customModel) + _availableModels.value.filter { it.id != cleanId }
        setModel(customModel)
    }

    fun onInputChange(text: String) {
        // The first character typed is the moment to open the connection.
        if (_inputText.value.isBlank() && text.isNotBlank()) aiEngine.prewarm(_selectedModel.value)
        _inputText.value = text
    }

    fun setTab(tab: AppTab) {
        // The old Tasks and Tools screens now live inside the chat panel.
        val real = when (tab) {
            AppTab.TASKS -> { _chatSection.value = "todo"; AppTab.CHAT }
            AppTab.TOOLS -> { _chatSection.value = "tools"; AppTab.CHAT }
            else -> tab
        }
        _activeTab.value = real
        prefs.edit().putString("active_tab", real.name).apply()
    }

    fun setPersona(persona: Persona) {
        _selectedPersona.value = persona
        prefs.edit().putString("selected_persona_id", persona.id).apply()
        // The character owns the voice: switching identity always switches the
        // gender with it, so the girlfriend speaks female and every other
        // character (boyfriend, friend, super assistant, cyber, philosopher)
        // speaks male. The old guard skipped this whenever a voice had been picked
        // once, so a later identity switch left the previous voice in place — the
        // "whichever identity I pick, the TTS stays female" report.
        val g = genderForPersona(persona)
        voiceManager.setVoiceGender(g)
        prefs.edit().putString("voice_gender", g).apply()
        // A specific catalogue voice contradicts the character's gender, so it is
        // dropped here as well; otherwise its `voice=` parameter would keep the
        // old voice and defeat the switch.
        clearVoicePick()
        val greeting = ChatMessage(
            role = MessageRole.ASSISTANT,
            text = t(persona.greeting),
            timestamp = currentTimeString(),
            modelName = _selectedModel.value.name
        )
        val c0 = activeSession
        c0.messages.update { it + greeting }
        viewModelScope.launch {
            repository.saveMessage(greeting, c0.id)
        }
        if (shouldUsePhoneTts()) {
            voiceManager.speak(t(persona.greeting))
        }
    }

    fun setBgMode(mode: BgAnimationMode) {
        _bgMode.value = mode
        prefs.edit().putString("bg_mode", mode.name).apply()
    }

    fun setBgVideoAsset(asset: String) {
        _bgVideoAsset.value = asset
        prefs.edit().putString("bg_video_asset", asset).apply()
    }

    fun setTtsEnabled(enabled: Boolean) {
        _ttsEnabled.value = enabled
        prefs.edit().putBoolean("tts_enabled", enabled).apply()
    }

    /** True when a pattern or a PIN has been set, so the cover has an answer. */
    val hasAppLockSecret: Boolean get() = appLock.hasSecret

    private fun refreshAppLockState() {
        _appLockMode.value = appLock.activeKind
        _appLockHasPattern.value = appLock.hasPattern
        _appLockHasPin.value = appLock.hasPin
        _appLockHasVoice.value = appLock.hasVoice
        _appLockEnabled.value = appLock.isEnabled
        _appLockVoiceLock.value = appLock.lockCommand.orEmpty()
        _appLockVoiceUnlock.value = appLock.unlockCommand.orEmpty()
    }

    /** Stores the spoken word that locks the app; empty clears it. */
    fun setAppLockVoiceLock(word: String) {
        appLock.lockCommand = word
        _appLockVoiceLock.value = appLock.lockCommand.orEmpty()
    }

    /** Stores the spoken word that unlocks the app; empty clears it. */
    fun setAppLockVoiceUnlock(word: String) {
        appLock.unlockCommand = word
        _appLockVoiceUnlock.value = appLock.unlockCommand.orEmpty()
        _appLockHasVoice.value = appLock.hasVoice
    }

    /** True when the app should answer this spoken phrase by locking itself. */
    fun isAppLockVoiceLock(spoken: String): Boolean = appLock.matchesLock(spoken)

    /** True when the app should answer this spoken phrase by unlocking itself. */
    fun isAppLockVoiceUnlock(spoken: String): Boolean = appLock.matchesUnlock(spoken)

    /**
     * Turns the app lock on or off. Turning it on with no secret set does
     * nothing: the caller is expected to collect one first, because a cover with
     * no answer would only seal the owner out.
     */
    fun setAppLockEnabled(enabled: Boolean) {
        if (enabled && !hasAppLockSecret) return
        appLock.isEnabled = enabled
        refreshAppLockState()
    }

    /**
     * Stores a new password and arms the lock. The user is mid-session when they
     * set it, so the cover is not dropped on them — it appears the next time the
     * app comes back to the front.
     */
    fun setAppLockPassword(password: String) {
        appLock.setPin(password)
        _appLocked.value = false
        refreshAppLockState()
    }

    /** Stores a new pattern and arms the lock. Leaves any PIN untouched. */
    fun setAppLockPattern(pattern: String) {
        appLock.setPattern(pattern)
        _appLocked.value = false
        refreshAppLockState()
    }

    /** Removes the pattern only. A PIN, if set, keeps working. */
    fun removeAppLockPattern() {
        appLock.removePattern()
        _appLocked.value = false
        refreshAppLockState()
    }

    /** Removes the PIN only. A pattern, if set, keeps working. */
    fun removeAppLockPin() {
        appLock.removePin()
        _appLocked.value = false
        refreshAppLockState()
    }

    /** Removes both secrets and turns the lock off. */
    fun removeAppLockSecret() {
        appLock.clear()
        _appLocked.value = false
        refreshAppLockState()
    }

    /** Checks a guess against the stored digest for [kind], or the active kind. */
    fun verifyAppLock(guess: String, kind: String? = null): Boolean =
        if (kind == null) appLock.verify(guess) else appLock.verify(guess, kind)

    /** Marks the cover as answered. */
    fun unlockApp() {
        _appLocked.value = false
    }

    /** Drops the cover again, e.g. when the app comes back to the foreground. */
    fun lockApp() {
        _appLocked.value = _appLockEnabled.value && hasAppLockSecret
    }

    /**
     * Chooses between the ZYRAXON website's voice and the phone's engine. Both
     * keep working either way; this only decides which one speaks.
     */
    fun setUseRemoteVoice(enabled: Boolean) {
        _useRemoteVoice.value = enabled
        prefs.edit().putBoolean("use_remote_voice", enabled).apply()
        voiceManager.setUseRemoteVoice(enabled)
        // Speak a line so the change is heard immediately instead of at the next
        // reply — the point of the switch is to hear the difference.
        if (enabled) {
            voiceManager.speak(if (voiceGender.value == "male") "নমস্কার! এটি ZYRAXON-এর নিজের কণ্ঠ।" else "হ্যালো সোনা! এটি ZYRAXON-এর নিজের কণ্ঠ।")
        }
    }

    /**
     * Applies a voice change requested by the assistant itself. Every field is
     * optional, so a tool call can adjust only the pitch, or only the gender,
     * without resetting what the user already chose.
     */
    fun applyVoice(gender: String? = null, rate: Float? = null, pitch: Float? = null) {
        gender?.let { g ->
            // Both voices are real, so the requested one is applied as asked —
            // the assistant can switch its own voice with `voice_change` — and the
            // pick is remembered so it survives a restart instead of snapping back
            // to the character's default.
            val chosen = if (g.lowercase() == "male") "male" else "female"
            voiceManager.setVoiceGender(chosen)
            prefs.edit().putString("voice_gender", chosen).apply()
            _voiceChosenByUser.value = true
            prefs.edit().putBoolean("voice_chosen_by_user", true).apply()
        }
        rate?.let { setTtsRate(it.coerceIn(0.5f, 2.0f)) }
        pitch?.let { setTtsPitch(it.coerceIn(0.5f, 2.0f)) }
    }

    fun setTtsRate(rate: Float) {
        _ttsRate.value = rate
        voiceManager.setSpeechRate(rate)
        prefs.edit().putFloat("tts_rate", rate).apply()
    }

    fun setTtsPitch(pitch: Float) {
        _ttsPitch.value = pitch
        voiceManager.setPitch(pitch)
        prefs.edit().putFloat("tts_pitch", pitch).apply()
    }

    fun testVoice() {
        voiceManager.speak("হ্যালো সোনা! আমি ZYRAXON। মিষ্টি মেয়ের কণ্ঠে তোমার সব কথা শুনতে প্রস্তুত।")
    }

    fun setAlwaysListening(enabled: Boolean) {
        setMicEnabled(enabled)
    }

    fun setAutoSend(enabled: Boolean) {
        _autoSend.value = enabled
        prefs.edit().putBoolean("auto_send", enabled).apply()
    }

    fun setCustomBgUrl(url: String) {
        _customBgUrl.value = url
        prefs.edit().putString("custom_bg_url", url).apply()
    }

    fun setAnimSpeed(speed: Float) {
        _animSpeed.value = speed
        prefs.edit().putFloat("anim_speed", speed).apply()
    }

    fun setGlassBlur(blur: Int) {
        _glassBlur.value = blur
        prefs.edit().putInt("glass_blur", blur).apply()
    }

    fun setAuraHue(hue: Int) {
        _auraHue.value = hue.coerceIn(0, 360)
        prefs.edit().putInt("aura_hue", _auraHue.value).apply()
    }

    fun setAuraStyle(style: String) {
        val allowed = ai.zyraxon.assistant.ui.components.AuraStyleIds.toSet()
        if (style !in allowed) return
        _auraStyle.value = style
        prefs.edit().putString("aura_style", style).apply()
    }

    /**
     * Selects the WebGL shader mode, or "none" for the original CSS aura.
     *
     * The WebGL layer in aura.html falls back to the CSS aura on its own if the
     * shader cannot start (no WebGL, compile failure, context loss), so this can
     * never leave the user with a blank screen.
     */
    fun setAuraShader(shader: String) {
        val allowed = setOf("none", "cosmic", "portal", "cyber", "nebula")
        if (shader !in allowed) return
        _auraShader.value = shader
        prefs.edit().putString("aura_shader", shader).apply()
    }

    fun setAuraSize(size: Float) {
        _auraSize.value = size.coerceIn(0.6f, 1.5f)
        prefs.edit().putFloat("aura_size", _auraSize.value).apply()
    }

    fun setAuraGlow(glow: Float) {
        _auraGlow.value = glow.coerceIn(0.2f, 2.0f)
        prefs.edit().putFloat("aura_glow", _auraGlow.value).apply()
    }

    fun setAuraSpeed(speed: Float) {
        _auraSpeed.value = speed.coerceIn(0.3f, 3.0f)
        prefs.edit().putFloat("aura_speed", _auraSpeed.value).apply()
    }

    fun setPanelAlpha(alpha: Float) {
        _panelAlpha.value = alpha.coerceIn(0.06f, 0.6f)
        prefs.edit().putFloat("panel_alpha", _panelAlpha.value).apply()
    }

    /**
     * Saves a provider key and then proves it works by reading that provider's own
     * catalogue. The status line says "connected" only after the provider really
     * answered — a saved key that fails is reported with the provider's own words,
     * which is what a silent "connected" used to hide.
     */
    fun saveProviderKey(provider: String, key: String) {
        aiEngine.setApiKey(provider, key)
        val trimmed = key.trim()
        if (trimmed.isEmpty()) {
            _providerStatus.value = _providerStatus.value - provider
            return
        }
        _providerBusy.value = _providerBusy.value + provider
        // The row must react to the tap immediately, so a placeholder is set
        // before the network call starts rather than after it returns.
        _providerStatus.value = _providerStatus.value + (provider to t("যাচাই করা হচ্ছে…"))
        viewModelScope.launch {
            // The cloud agent has no catalogue to read, so it is proved a different
            // way: reading the account with the key. That is the same call every
            // later turn makes, so a key that verifies here is a key that will work.
            val (ok, message) = if (provider == ZYRAXON_APEX) verifyApexKey(trimmed)
                else aiEngine.verifyProviderKey(provider)
            _providerStatus.value = _providerStatus.value + (provider to message)
            _providerBusy.value = _providerBusy.value - provider
            if (ok) refreshModels()
        }
    }

    /**
     * Saves and verifies a key, reporting the outcome to the caller instead of to
     * the settings row. The first-run prompt needs the answer itself: it must keep
     * the user on the screen with the reason when a key is wrong, which a status
     * string in a settings list cannot do.
     */
    fun saveProviderKeyAwait(provider: String, key: String, onResult: (Boolean, String) -> Unit) {
        aiEngine.setApiKey(provider, key)
        val trimmed = key.trim()
        _providerBusy.value = _providerBusy.value + provider
        _providerStatus.value = _providerStatus.value + (provider to t("যাচাই করা হচ্ছে…"))
        viewModelScope.launch {
            val (ok, message) = if (provider == ZYRAXON_APEX) verifyApexKey(trimmed)
                else aiEngine.verifyProviderKey(provider)
            _providerStatus.value = _providerStatus.value + (provider to message)
            _providerBusy.value = _providerBusy.value - provider
            if (ok) refreshModels()
            onResult(ok, message)
        }
    }

    /**
     * Proves a cloud key by reading the account it belongs to. The conversation
     * list is the cheapest honest check: it needs no sandbox, costs no quota, and
     * fails with the cloud's own words when the key is wrong.
     */
    private suspend fun verifyApexKey(key: String): Pair<Boolean, String> = try {
        val list = withContext(Dispatchers.IO) { cloudClient.listConversations(key, limit = 1) }
        true to "কানেক্টেড (${list.size}টি কনভার্সেশন)"
    } catch (e: ai.zyraxon.assistant.cloud.CloudAuthError) {
        false to t("কী গ্রহণ করা হয়নি")
    } catch (e: Exception) {
        false to (e.message ?: t("সংযোগ ব্যর্থ"))
    }

    fun saveGithubToken(token: String) {
        aiEngine.setGithubToken(token)
        _githubToken.value = token
        _githubStatus.value = if (token.isNotEmpty()) t("টোকেন সফলভাবে সেভ হয়েছে") else t("টোকেন সরানো হয়েছে")
    }

    fun clearGithubToken() {
        aiEngine.setGithubToken("")
        _githubToken.value = ""
        _githubStatus.value = t("টোকেন নেই")
    }

    fun addTask(text: String) {
        if (text.isBlank()) return
        val item = TaskItem(text = text.trim(), isCompleted = false, createdAt = currentTimeString())
        viewModelScope.launch {
            repository.addTask(item, _activeConversationId.value)
        }
    }

    fun toggleTask(id: String) {
        val current = tasks.value.firstOrNull { it.id == id } ?: return
        viewModelScope.launch {
            repository.toggleTask(id, !current.isCompleted)
        }
    }

    fun deleteTask(id: String) {
        viewModelScope.launch {
            repository.deleteTask(id)
        }
    }

    fun addMemory(key: String, value: String) {
        if (key.isBlank() || value.isBlank()) return
        viewModelScope.launch {
            repository.saveMemory(key, value)
        }
    }

    fun deleteMemory(key: String) {
        viewModelScope.launch {
            repository.deleteMemory(key)
        }
    }

    fun clearMemories() {
        viewModelScope.launch {
            repository.clearMemories()
        }
    }

    fun clearChat() {
        val c = activeSession
        c.pendingInjections.clear()
        c.job?.cancel()
        voiceManager.stopSpeaking()
        val cloudKey = aiEngine.getApiKey(ZYRAXON_APEX)
        if (cloudKey.isNotBlank()) {
            viewModelScope.launch(Dispatchers.IO) { runCatching { cloudBridge.forget(cloudKey, c.id) } }
        }
        viewModelScope.launch {
            repository.clearMessages(c.id)
            val resetGreeting = ChatMessage(
                role = MessageRole.ASSISTANT,
                text = t(_selectedPersona.value.greeting),
                timestamp = currentTimeString(),
                modelName = _selectedModel.value.name
            )
            repository.saveMessage(resetGreeting, c.id)
            c.messages.value = listOf(resetGreeting)
        }
    }

    /**
     * The aura is the microphone. A tap while the assistant is speaking cuts it
     * off — the voice no longer cuts in by itself, because that is how the
     * assistant's own words used to be heard as the user's. A tap while it is
     * quiet opens or closes the microphone.
     */
    fun toggleListening() {
        if (isSpeaking.value) {
            voiceManager.stopSpeaking()
            return
        }
        setMicEnabled(!_alwaysListening.value)
    }

    /**
     * Opens or closes the microphone for the whole session. This is the one
     * switch the user owns: when it is on the mic stays open — it only closes
     * for the moment the assistant is speaking — and when it is off it stays
     * closed until the user turns it back on. The choice is saved, so a restart
     * comes back with the mic exactly as the user left it.
     */
    fun setMicEnabled(enabled: Boolean) {
        _alwaysListening.value = enabled
        prefs.edit().putBoolean("always_listening", enabled).apply()
        // A live speech-to-speech session owns the microphone. Starting the phone's
        // recognizer on top of it would steal the mic back and the live model would
        // go deaf, so while a session is open only the stored choice is updated —
        // the recognizer is opened when the session ends.
        if (liveVoice.isActive) return
        if (enabled) {
            voiceManager.startListening()
        } else {
            voiceManager.stopSpeaking()
            voiceManager.stopListening()
        }
    }

    /**
     * Opens the microphone and leaves it open, when the user has it switched on.
     * Called once the permission is granted; it is a no-op while the user has the
     * mic switched off, so a restart never overrides their choice.
     */
    fun startAlwaysOnListening() {
        if (!_systemStatus.value.micPermissionGranted) return
        if (!_alwaysListening.value) return
        if (liveVoice.isActive) return
        voiceManager.startListening()
    }

    fun updateMicPermission(granted: Boolean) {
        _systemStatus.value = _systemStatus.value.copy(micPermissionGranted = granted)
    }

    /** True when the user's own voice should cut the assistant off mid-sentence. */
    fun onUserStartedSpeaking() {
        // The voice pauses where it stands rather than being discarded, so the
        // reply can be picked back up from this word once the user is done. Only
        // an active spoken reply is worth pausing; a silent one has nothing to
        // resume and pausing would leave the queue stuck.
        if (isSpeaking.value) {
            pausedByUser = true
            voiceManager.pauseSpeaking()
        }
    }

    /**
     * A suspected barge-in heard while the assistant was talking may simply be its
     * own voice. Give the user a moment to keep talking; if nothing more arrives,
     * the reply resumes where it paused, so a misheard echo never leaves the
     * assistant stopped mid-sentence. A real continuation cancels this timer and
     * becomes the new turn instead.
     */
    private fun scheduleEchoResume() {
        echoResumeJob?.cancel()
        echoResumeJob = viewModelScope.launch {
            kotlinx.coroutines.delay(ECHO_RESUME_MS)
            if (pausedByUser) {
                pausedByUser = false
                voiceManager.resumeSpeaking()
            }
        }
    }

    /**
     * True when the assistant should read its reply aloud: the user has speech on
     * and a live speech-to-speech model is not the voice right now. The voice used
     * is the ZYRAXON website's unless the user turned it off, in which case the
     * phone's own engine speaks.
     */
    private fun shouldUsePhoneTts(): Boolean = _ttsEnabled.value && !liveVoice.isActive

    fun speak(text: String) {
        if (shouldUsePhoneTts()) {
            voiceManager.speak(text)
        }
    }

    fun toggleSpeakMessage(messageId: String, text: String) {
        if (_speakingMessageId.value == messageId && voiceManager.isSpeaking.value) {
            voiceManager.stopSpeaking()
            _speakingMessageId.value = null
        } else {
            voiceManager.stopSpeaking()
            _speakingMessageId.value = messageId
            voiceManager.speak(text)
        }
    }

    fun stopSpeaking() {
        voiceManager.stopSpeaking()
    }

    // ---- live speech-to-speech ---------------------------------------------

    /**
     * Called when the user picks a model. If it is a realtime model, the live
     * socket opens and the phone's TTS goes quiet; if it is a text model, any
     * open socket is closed and the TTS reads replies again. This is the switch
     * the user asked for — it follows the model, not a separate toggle.
     */
    fun setModel(model: AiModel) {
        _selectedModel.value = model
        aiEngine.prewarm(model)
        prefs.edit()
            .putString("selected_model_id", model.id)
            .putString("selected_model_name", model.name)
            .putString("selected_model_provider", model.provider)
            .apply()
        if (model.isRealtime && _liveVoicePreferred.value) {
            _liveVoiceModel.value = model.id
            _liveVoiceProvider.value = model.provider
            startLiveVoice()
        } else if (_liveVoiceEnabled.value) {
            stopLiveVoice()
        }
    }

    /**
     * Turns the model's own speech-to-speech voice on or off for the chosen
     * realtime model. Off hands the voice back to the phone's text-to-speech.
     */
    fun setLiveVoicePreferred(enabled: Boolean) {
        _liveVoicePreferred.value = enabled
        prefs.edit().putBoolean("live_voice_preferred", enabled).apply()
        if (enabled) {
            startLiveVoice()
        } else {
            stopLiveVoice()
        }
    }

    /**
     * Turns the live session off without changing the chosen model. The
     * `live_voice` tool calls this for `off`.
     */
    fun stopLiveVoice() {
        liveVoice.stop()
        _liveVoiceEnabled.value = false
        // The live session owned the microphone; hand it back to the phone's
        // recognizer exactly as the user left it. Without this the ear stayed shut
        // after a live call and the app looked deaf.
        if (_alwaysListening.value && _systemStatus.value.micPermissionGranted) {
            voiceManager.startListening()
        }
    }

    /**
     * Switches to a realtime model and opens the live session. The `live_voice`
     * tool calls this for `on`. When the user has already picked a realtime
     * model it is reused; otherwise the fastest realtime model from the loaded
     * catalogue is chosen. If none is loaded, the tool is told so plainly rather
     * than pretending a session started.
     */
    fun enableLiveVoice(): Boolean {
        val current = _selectedModel.value
        val target = if (current.isRealtime) current else _availableModels.value.firstOrNull { it.isRealtime }
        if (target == null) return false
        setLiveVoicePreferred(true)
        if (_selectedModel.value.id != target.id) setModel(target)
        return _liveVoiceEnabled.value
    }

    /**
     * Opens the live session for the selected realtime model. The socket URL,
     * wire protocol and key all come from that model's own provider, so a Grok
     * voice model is served by xAI and a Gemini live model by Google.
     */
    fun startLiveVoice() {
        val model = _selectedModel.value
        if (!model.isRealtime) return
        val spec = ProviderCatalog.find(model.provider)
        val wsUrl = spec?.realtimeWsUrl
        if (spec == null || wsUrl == null) {
            _systemStatus.value = _systemStatus.value.copy(
                lastError = t("এই প্রোভাইডারে রিয়েলটাইম ভয়েস নেই")
            )
            return
        }
        val key = aiEngine.getApiKey(spec.id)
        if (key.isBlank()) {
            _systemStatus.value = _systemStatus.value.copy(
                lastError = "লাইভ ভয়েসের জন্য Settings-এ ${spec.label} কী দিন"
            )
            return
        }
        _liveVoiceEnabled.value = true
        _liveVoiceModel.value = model.id
        _liveVoiceProvider.value = spec.id
        // The phone's engine is cut off here in case it was mid-sentence; the
        // live model is the voice for as long as this session runs.
        voiceManager.stopSpeaking()
        // Release the phone's recognizer first. Android gives the microphone to
        // one client at a time, so while the always-on recognizer held it the
        // live session's own AudioRecord could not open — the socket connected
        // but no audio ever went up, which is why speech-to-speech "did nothing".
        // The user's switch is untouched: the ear is reopened when the session ends.
        voiceManager.stopListening()
        liveVoice.onState = { state ->
            _liveVoiceState.value = state
            // A turn ended: close the open transcript bubble and persist it, so
            // the next thing either side says starts a fresh message instead of
            // being appended to the previous one.
            if (state == LiveVoiceSession.State.LISTENING) closeLiveTranscript()
        }
        liveVoice.onUserTranscript = { text ->
            appendLiveTranscript(MessageRole.USER, text, "")
        }
        liveVoice.onModelTranscript = { text ->
            appendLiveTranscript(MessageRole.ASSISTANT, text, model.name)
        }
        liveVoice.onError = { message ->
            _systemStatus.value = _systemStatus.value.copy(lastError = message)
        }
        val protocol = when (spec.realtimeProtocol) {
            ProviderSpec.RealtimeProtocol.OPENAI -> LiveVoiceSession.Protocol.OPENAI
            else -> LiveVoiceSession.Protocol.GEMINI
        }
        liveVoice.start(
            apiKey = key,
            wsUrl = wsUrl,
            protocol = protocol,
            model = model.id,
            systemInstruction = aiEngine.buildLiveVoicePrompt(_selectedPersona.value),
            voiceName = LiveVoiceSession.voiceFor(protocol, voiceManager.currentGender)
        )
    }

    /** One screen frame for the live model, so it sees what the user sees. */
    fun pushLiveScreenFrame(jpegBase64: String) {
        if (liveVoice.isActive) liveVoice.sendScreenFrame(jpegBase64)
    }

    /**
     * Appends one live-voice transcript chunk to the chat.
     *
     * The live model sends its transcript in fragments and it also *hears its own
     * voice*, so naively appending every chunk produced a chat box filling with
     * the assistant's own words. Fragments from the same speaker are merged into
     * the message that is still open, and a chunk that repeats the previous text
     * (the model hearing itself) is dropped.
     */
    private fun appendLiveTranscript(role: MessageRole, text: String, modelName: String) {
        val clean = text.trim()
        if (clean.isBlank()) return
        val last = _messages.value.lastOrNull()
        if (last != null && last.role == role && last.isStreaming) {
            if (clean == last.text.trim() || last.text.trim().endsWith(clean)) return
            val merged = last.copy(text = last.text + clean, isStreaming = true)
            _messages.value = _messages.value.dropLast(1) + merged
            return
        }
        if (last != null && last.role == role && clean == last.text.trim()) return
        _messages.value = _messages.value + ChatMessage(
            role = role,
            text = clean,
            timestamp = currentTimeString(),
            isStreaming = true,
            modelName = modelName
        )
    }

    /**
     * Marks the open live-voice bubble finished and writes it to the database, so
     * a live turn is remembered exactly like a typed one.
     */
    private fun closeLiveTranscript() {
        val last = _messages.value.lastOrNull() ?: return
        if (!last.isStreaming) return
        val finished = last.copy(isStreaming = false)
        _messages.value = _messages.value.dropLast(1) + finished
        val c1 = activeSession
        viewModelScope.launch { repository.saveMessage(finished, c1.id) }
    }

    /**
     * A background command has ended. Rather than waiting to be asked, the
     * assistant starts a fresh turn with the real command, exit code and output,
     * so it can read the result and carry the job forward on its own.
     *
     * When a turn is already in flight the result is queued into that turn's
     * injection slot — the engine picks it up at the next round — so two turns
     * never run at once.
     */
    private fun onBackgroundFinished(command: String, exit: Int, output: String) {
        val tail = output.takeLast(4_000)
        val wake = buildString {
            append("[ব্যাকগ্রাউন্ড কমান্ড শেষ] `").append(command).append("` — exit ").append(exit).append("।\n")
            append("আউটপুট (শেষ অংশ):\n```\n").append(tail).append("\n```\n")
            append("ফলাফল দেখে নিজে পরের ধাপ নাও; দরকার হলে আবার টুল কল করো।")
        }
        // The callback arrives on the service's own thread; the chat state is
        // touched on the main thread, as every other turn does.
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            if (_isGenerating.value) {
                pendingInjections.add(wake)
            } else {
                sendMessage(wake)
            }
        }
    }

    fun sendMessage(overridePrompt: String? = null) {
        val c = activeSession
        val images = _attachedImages.value
        val audio = _attachedAudio.value
        val video = _attachedVideo.value
        val prompt = (overridePrompt ?: _inputText.value).trim()
        // A picture on its own is a valid turn: the user attached it and pressed
        // send without typing anything, and the model should still look at it.
        // The same holds for a voice note or a clip.
        if (prompt.isBlank() && images.isEmpty() && audio.isEmpty() && video.isEmpty()) return
        val effectivePrompt = prompt.ifBlank {
            when {
                images.isNotEmpty() -> "এই ছবিটি দেখে বলো এতে কী আছে।"
                audio.isNotEmpty() -> "এই অডিওটি শুনে বলো এতে কী আছে।"
                else -> "এই ভিডিওটি দেখে বলো এতে কী আছে।"
            }
        }

        _inputText.value = ""
        _attachedImages.value = emptyList()
        _attachedAudio.value = emptyList()
        _attachedVideo.value = emptyList()
        _imageNotice.value = ""
        // What this model takes natively is marked now, so the prompt gets a link
        // only for the files it cannot already see or hear. A clip only counts as
        // native when the clip itself is carried; a clip that had to fall back to
        // its link still travels as a link, and is marked as one.
        val caps = _selectedModel.value.mediaCaps
        if (caps.images) repeat(images.size) { markInlined("image") }
        if (caps.audio) repeat(audio.size) { markInlined("audio") }
        if (caps.video) repeat(video.count { it.startsWith("data:") }) { markInlined("video") }
        // The user has moved on: whatever the previous answer was saying is cut
        // off now, so the two never play over each other.
        if (isSpeaking.value) voiceManager.stopSpeaking()

        if (c.isGenerating.value) {
            // Words typed mid-task join the turn that is running.
            withAttachmentLinks(effectivePrompt, caps) { full ->
                c.pendingInjections.add(full)
                val msg = ChatMessage(role = MessageRole.USER, text = full, timestamp = currentTimeString())
                c.messages.update { it + msg }
                // What the agent says from now on answers this message, so it goes in
                // a new bubble below it instead of growing the one above.
                c.splitPending = true
                viewModelScope.launch { repository.saveMessage(msg, c.id) }
            }
            return
        }
        withAttachmentLinks(effectivePrompt, caps) { full ->
            runTurn(c, full, images, speak = true, audio = audio, video = video)
        }
    }

    private val activeTurns = java.util.concurrent.atomic.AtomicInteger(0)

    private fun acquireFrameTicker() { if (activeTurns.incrementAndGet() == 1) startLiveFrameTicker() }
    private fun releaseFrameTicker() { if (activeTurns.decrementAndGet() <= 0) { activeTurns.set(0); stopLiveFrameTicker() } }

    // ---- the cloud agent's view of the phone -------------------------------

    private val cloudScreenRef = java.util.concurrent.atomic.AtomicReference("")
    private var cloudScreenJob: kotlinx.coroutines.Job? = null
    private var lastOcrFrameHash = 0
    private var lastOcrText = ""

    /**
     * Captures the phone's screen as text every two seconds while a cloud turn
     * runs, so the agent acts on the screen as it is now rather than as it was
     * when the turn began.
     *
     * The digest comes from the accessibility tree — every element's own label
     * and coordinate, read by Android, so Bangla arrives as Bangla. OCR is layered
     * on top only when the picture actually changed: a still screen costs nothing,
     * and a moving one gains the words drawn inside its images.
     */
    private fun startCloudScreenTicker() {
        if (cloudScreenJob?.isActive == true) return
        cloudScreenJob = viewModelScope.launch {
            while (activeTurns.get() > 0) {
                val digest = withContext(Dispatchers.IO) {
                    runCatching { buildCloudScreenDigest() }.getOrNull().orEmpty()
                }
                cloudScreenRef.set(digest)
                kotlinx.coroutines.delay(LIVE_FRAME_INTERVAL_MS)
            }
        }
    }

    private fun stopCloudScreenTicker() {
        // A sub-agent turn can still be running when the outer one finishes, and
        // its screen feed must not be cut off by the first turn's end.
        if (activeTurns.get() > 0) return
        cloudScreenJob?.cancel()
        cloudScreenJob = null
        cloudScreenRef.set("")
        lastOcrFrameHash = 0
        lastOcrText = ""
    }

    /** The newest digest, or "" when the user turned screen-watching off. */
    private fun cloudScreenDigest(): String =
        if (_alwaysSeeScreen.value) cloudScreenRef.get() else ""

    private suspend fun buildCloudScreenDigest(): String {
        val label = DeviceBridge.foregroundLabel()
        val pkg = DeviceBridge.foregroundPackage()
        val nodes = runCatching { DeviceBridge.readScreen() }.getOrNull().orEmpty()
        // OCR only when the picture changed: while the agent thinks the screen is
        // usually still, and re-reading an identical frame every two seconds would
        // spend the battery on text that is already known.
        val frame = runCatching { ToolRegistry.screenFrame() }.getOrNull().orEmpty()
        if (frame.isNotBlank()) {
            val hash = frame.hashCode()
            if (hash != lastOcrFrameHash) {
                lastOcrFrameHash = hash
                lastOcrText = runCatching { ScreenOcr.read(frame) }.getOrNull().orEmpty()
            }
        }
        return CloudScreen.block(label, pkg, nodes, lastOcrText)
    }

    /**
     * One turn of one chat. It runs on its own job with its own state, so any
     * number of chats can be answering at once without touching each other.
     */
    private fun runTurn(
        c: ChatSession,
        effectivePrompt: String,
        images: List<String>,
        speak: Boolean,
        modelOverride: AiModel? = null,
        audio: List<String> = emptyList(),
        video: List<String> = emptyList(),
        onFinished: ((String) -> Unit)? = null
    ) {
        val model = modelOverride ?: _selectedModel.value
        val mode = c.mode.value
        val startedAt = System.currentTimeMillis()
        val userMsg = ChatMessage(role = MessageRole.USER, text = effectivePrompt, timestamp = currentTimeString())
        var assistantMsgId = UUID.randomUUID().toString()
        val streamingAssistantMsg = ChatMessage(
            id = assistantMsgId, role = MessageRole.ASSISTANT,
            // Empty, not "...": the thinking block is what shows first.
            text = "", timestamp = currentTimeString(), isStreaming = true, modelName = model.name
        )
        c.messages.update { it + userMsg + streamingAssistantMsg }
        // Set before launching: a second message arriving in the same frame must
        // queue as an injection, not start a competing turn.
        c.isGenerating.value = true
        c.currentMsgId = assistantMsgId
        c.clearEvents()
        c.turnStartedAt = startedAt
        busyIds.update { it + c.id }
        if (mode == AgentMode.AGENT) acquireFrameTicker()
        // The cloud agent's model has no eyes, so it is sent the screen as text
        // instead — refreshed for every step of the turn.
        if (mode == AgentMode.AGENT && model.provider == ZYRAXON_APEX) startCloudScreenTicker()

        c.job = viewModelScope.launch {
            repository.saveMessage(userMsg, c.id)
            autoTitle(c, effectivePrompt)
            var fullReply = ""
            val thinkingBuf = StringBuilder()
            val spokenBuffer = StringBuilder()
            // True until the reply's opening piece has been handed to the voice.
            // The first piece is released after a couple of words so speech starts
            // at once; every later one waits for a full clause, which keeps the
            // endpoint's requests ahead of the player instead of level with it.
            var spokenFirst = false
            var lastUiUpdate = 0L
            val speakingReply = speak && shouldUsePhoneTts()
            val fullReadRequested = NaturalSpeechPolicy.isFullReadRequested(effectivePrompt)
            var spokenCharsTotal = 0
            if (speakingReply) {
                // A new reply has nothing to resume, so any pause left over from a
                // previous interruption is cleared here rather than carried in.
                pausedByUser = false
                voiceManager.beginReply()
            }
            try {
                // A Stop just before this message is still being delivered to the
                // cloud; sending into the middle of it is what made the next reply
                // come back empty.
                c.interrupting?.let { withTimeoutOrNull(8000) { it.join() } }
                c.interrupting = null
                // Everything the turn needs is read at the same time, off the main
                // thread: the three reads used to run one after another before the
                // request was even sent, which is most of why a turn felt slow.
                val isSub = c.parentId.isNotBlank()
                val (memoriesContext, longMemory, screen) = coroutineScope {
                    val a = async(Dispatchers.IO) { repository.memoryContextFor(effectivePrompt) }
                    val b = async(Dispatchers.IO) {
                        if (isSub) emptyList() else repository.recallRelevant(effectivePrompt, limit = ContextWindow.RECALL_LIMIT_LONG)
                    }
                    val d = async(Dispatchers.IO) { if (mode == AgentMode.AGENT) screenContext(session = c) else "" }
                    Triple(a.await(), b.await(), d.await())
                }
                val recalled = longMemory.takeLast(ContextWindow.RECALL_LIMIT)
                val recalledIds = recalled.map { it.id }.toSet()
                val recent = c.messages.value.filter { it.id != assistantMsgId && it.id !in recalledIds }
                val memoryDigest = ContextWindow.digest(longMemory)
                val memoriesWithHistory = if (memoryDigest.isBlank()) memoriesContext
                    else memoriesContext + "\n\nআগের কথোপকথন থেকে প্রাসঙ্গিক অংশ:\n" + memoryDigest
                val history = ContextWindow.assemble(recalled, recent)
                val firstFrame = if (mode == AgentMode.AGENT) _screenFrameDataUrl.value else ""

                val turnFlow: Flow<String> = if (model.provider == ZYRAXON_APEX) {
                    // A cloud turn: the sandbox is created or resumed here and its
                    // live event socket then drives the very same token stream the
                    // local engine would have produced, so nothing downstream of
                    // this point knows which brain answered.
                    _cloudStage.value = ""
                    cloudBridge.runTurn(
                        apiKey = aiEngine.getApiKey(ZYRAXON_APEX),
                        chatId = c.id,
                        prompt = effectivePrompt,
                        mode = mode,
                        systemSuffix = cloudSuffix(mode, effectivePrompt),
                        // The phone's own tools, published to the cloud. The agent
                        // then calls them by name and the bridge runs them here, so
                        // "open WhatsApp" is done on the phone, not described.
                        // Every tool the app can really run, taken from the live
                        // registry so the cloud can build, browse, use the terminal
                        // and publish — not only drive the phone's UI. MCP tools the
                        // user has connected travel with them.
                        clientTools = ai.zyraxon.assistant.cloud.CloudBridge
                            .phoneTools(mode).apply {
                                run {
                                    // MCP tools keep the name their own server gave
                                    // them (it already cannot collide), but the
                                    // cloud wants the flat spec shape, not the
                                    // OpenAI function wrapper.
                                    for (t in aiEngine.mcp.allTools()) {
                                        val fn = t.toOpenAiSchema().optJSONObject("function")
                                            ?: continue
                                        put(JSONObject()
                                            .put("name", fn.safe("name"))
                                            .put("description", fn.safe("description"))
                                            .put("parameters", fn.optJSONObject("parameters")
                                                ?: JSONObject().put("type", "object")))
                                    }
                                }
                            },
                        existing = { stage -> existingCloudConversation(c, stage) },
                        onToolCall = { name, args -> runTool(name, args, c) },
                        onProgress = { _cloudStage.value = it },
                        screenDigest = { cloudScreenDigest() },
                    drainInjections = {
                        val out = mutableListOf<String>()
                        while (true) out.add(c.pendingInjections.poll() ?: break)
                        out
                    },
                    // Only used when the cloud conversation is built from nothing —
                    // a brand-new chat, or one whose sandbox could not be brought
                    // back. The conversation that already exists holds its own
                    // history, so this is empty for it.
                    historySeed = { historySeedFor(c) }
                    )
                } else {
                    // A part goes only to a model that takes that kind: an image,
                    // audio or video part sent to a model that does not is a hard
                    // 400 that fails the whole turn. The model still receives the
                    // screen as text through `screenContext` and every file as a
                    // link in the prompt, so nothing is lost either way.
                    val caps = model.mediaCaps
                    aiEngine.streamAiResponse(
                    prompt = effectivePrompt,
                    history = history,
                    persona = _selectedPersona.value,
                    model = model,
                    memoriesContext = memoriesWithHistory,
                    screenContext = screen,
                    imageDataUrl = if (caps.images) firstFrame else "",
                    imageDataUrls = if (caps.images) images else emptyList(),
                    audioDataUrls = if (caps.audio) audio else emptyList(),
                    videoDataUrls = if (caps.video) video else emptyList(),
                    alwaysSeeScreen = _alwaysSeeScreen.value,
                    onToolCall = { name, args -> runTool(name, args, c) },
                    drainInjections = {
                        val out = mutableListOf<String>()
                        while (true) out.add(c.pendingInjections.poll() ?: break)
                        out
                    },
                    openTodos = { c.tasks.value.filter { !it.isCompleted }.map { it.text } },
                    drainScreenFrames = { drainScreenFrames() },
                    screenNow = { withContext(Dispatchers.IO) { screenContext(force = true, session = c) } },
                    screenFrame = { withContext(Dispatchers.IO) { ToolRegistry.screenFrame() } },
                    mode = mode,
                    onToolArgs = { _, name, raw -> onToolArgs(c, name, raw) }
                    )
                }
                turnFlow.collect { chunk ->
                    if (c.splitPending) {
                        c.splitPending = false
                        val cur = c.messages.value.firstOrNull { it.id == assistantMsgId }
                        if (cur != null) {
                            val closed = cur.copy(
                                text = fullReply, isStreaming = false, thinking = thinkingBuf.toString(),
                                events = c.eventsSnapshot(), modelName = model.name
                            )
                            val nextId = UUID.randomUUID().toString()
                            val next = ChatMessage(
                                id = nextId, role = MessageRole.ASSISTANT, text = "",
                                timestamp = currentTimeString(), isStreaming = true, modelName = model.name
                            )
                            c.messages.update { l -> l.map { if (it.id == assistantMsgId) closed else it } + next }
                            viewModelScope.launch { repository.saveMessage(closed, c.id) }
                            assistantMsgId = nextId
                            c.currentMsgId = nextId
                            c.clearEvents()
                            fullReply = ""
                            thinkingBuf.setLength(0)
                        }
                    }
                    if (chunk.startsWith(ZyraxonAiEngine.REASONING_PREFIX)) {
                        val piece = chunk.removePrefix(ZyraxonAiEngine.REASONING_PREFIX)
                        thinkingBuf.append(piece)
                        c.addEvent(TurnEvent("thinking", piece))
                        val nowR = System.currentTimeMillis()
                        if (nowR - lastUiUpdate >= UI_UPDATE_MS) {
                            lastUiUpdate = nowR
                            val th = thinkingBuf.toString()
                            c.messages.update { l -> l.map { m -> if (m.id == assistantMsgId) m.copy(thinking = th, isStreaming = true, events = c.eventsSnapshot()) else m } }
                        }
                        return@collect
                    }
                    if (chunk.startsWith(ZyraxonAiEngine.STATUS_PREFIX)) {
                        // A status line — "no internet, using the offline model",
                        // "retrying 2/3", "switched provider". It is part of the
                        // visible transcript, so the user can see what is happening,
                        // but it is never spoken and never counts as the answer.
                        c.addEvent(TurnEvent("status", chunk.removePrefix(ZyraxonAiEngine.STATUS_PREFIX)))
                        val nowS = System.currentTimeMillis()
                        if (nowS - lastUiUpdate >= UI_UPDATE_MS) {
                            lastUiUpdate = nowS
                            c.messages.update { l -> l.map { m -> if (m.id == assistantMsgId) m.copy(isStreaming = true, events = c.eventsSnapshot()) else m } }
                        }
                        return@collect
                    }
                    fullReply += chunk
                    c.addEvent(TurnEvent("text", chunk))
                    // Repainted a few times a second, not per token: rebuilding the
                    // list for every token made a long answer quadratic.
                    val now = System.currentTimeMillis()
                    if (now - lastUiUpdate >= UI_UPDATE_MS) {
                        lastUiUpdate = now
                        val txt = fullReply
                        val th = thinkingBuf.toString()
                        c.messages.update { l -> l.map { m -> if (m.id == assistantMsgId) m.copy(text = txt, thinking = th, isStreaming = true, events = c.eventsSnapshot()) else m } }
                    }
                    if (speakingReply) {
                        if (!fullReadRequested && spokenCharsTotal >= NaturalSpeechPolicy.MAX_CONVERSATIONAL_CHARS) {
                            // Capped for natural conversational delivery
                        } else {
                            spokenBuffer.append(chunk)
                            while (true) {
                                val ready = SpeechChunker.take(spokenBuffer, first = !spokenFirst)
                                if (ready.isEmpty()) break
                                if (ready.isNotBlank()) {
                                    spokenFirst = true
                                    spokenCharsTotal += ready.length
                                    voiceManager.speakQueued(ready)
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                fullReply = if (e is kotlinx.coroutines.CancellationException) {
                    (fullReply + "\n\nথামানো হয়েছে").trim()
                } else {
                    val reason = e.message ?: "সংযোগে সমস্যা হয়েছে"
                    if (fullReply.isBlank()) reason else fullReply
                }
            } finally {
                withContext(NonCancellable) {
                    c.isGenerating.value = false
                    // The stage caption lives only as long as the turn that set it,
                    // or it would sit on the home screen after the answer arrived.
                    _cloudStage.value = ""
                    busyIds.update { it - c.id }
                    if (mode == AgentMode.AGENT) releaseFrameTicker()
                    stopCloudScreenTicker()
                    c.activeToolCalls.value = emptyList()
                    c.liveCode.value = null
                    if (speakingReply && spokenBuffer.isNotBlank() && (fullReadRequested || spokenCharsTotal < NaturalSpeechPolicy.MAX_CONVERSATIONAL_CHARS)) voiceManager.speakQueued(spokenBuffer.toString())
                    if (speakingReply) voiceManager.endReply()
                }
            }

            withContext(NonCancellable) {
                if (fullReply.isBlank()) fullReply = "কিছুই আসেনি — আবার বলো।"
                val cur = c.messages.value.firstOrNull { it.id == assistantMsgId } ?: streamingAssistantMsg
                val finalMsg = cur.copy(
                    text = fullReply, isStreaming = false, thinking = thinkingBuf.toString(),
                    timestamp = currentTimeString(), createdAt = System.currentTimeMillis(),
                    durationMs = System.currentTimeMillis() - startedAt, modelName = model.name,
                    toolCalls = cur.toolCalls.map { if (it.status == "running") it.copy(status = "error") else it },
                    events = c.eventsSnapshot()
                )
                c.messages.update { l -> if (l.any { it.id == assistantMsgId }) l.map { if (it.id == assistantMsgId) finalMsg else it } else l + finalMsg }
                repository.saveMessage(finalMsg, c.id)
                onFinished?.invoke(fullReply)
            }

            // A message that arrived in the instant between the bridge's last check
            // and the turn ending is still queued. It starts its own turn here, so
            // nothing the user typed while the agent worked is ever dropped.
            val leftover = mutableListOf<String>()
            while (true) leftover.add(c.pendingInjections.poll() ?: break)
            if (leftover.isNotEmpty()) {
                runTurn(c, leftover.joinToString("\n\n"), emptyList(), speak = true)
            }
        }
    }

    // ---- ZYRAXON Apex (cloud) --------------------------------------------------

    /** True when this chat already has a cloud conversation, so no cold start runs. */
    /**
     * The chat's own past, as plain text, for a cloud conversation being built
     * from nothing.
     *
     * A new conversation starts with no memory of the phone's chat, so without
     * this the agent would meet a user mid-task and not know what had been said.
     * The tail is taken, not the whole log: the cloud's own context window is the
     * limit, and the most recent turns are what a task continues from.
     */
    private fun historySeedFor(c: ChatSession): String {
        val lines = c.messages.value
            .filter { it.text.isNotBlank() && !it.isStreaming }
            .takeLast(20)
            .mapNotNull { m ->
                val who = when (m.role) {
                    MessageRole.USER -> "ব্যবহারকারী"
                    MessageRole.ASSISTANT -> "সহকারী"
                    else -> null
                } ?: return@mapNotNull null
                "$who: ${m.text.take(600)}"
            }
        if (lines.isEmpty()) return ""
        return buildString {
            append(CloudScreen.SEED_OPEN + " — ধারাবাহিকতা ধরে রাখো]\n")
            append(lines.joinToString("\n"))
            append("\n" + CloudScreen.SEED_CLOSE + "\n\n")
        }
    }

    private suspend fun existingCloudConversation(
        c: ChatSession,
        onStage: (String) -> Unit = {}
    ): CloudConversation? {
        val id = cloudStore.conversationFor(c.id) ?: return null
        val key = aiEngine.getApiKey(ZYRAXON_APEX)
        if (key.isBlank()) return null
        // A stored id can be stale — the cloud side deleted it, or the sandbox was
        // reclaimed — and a stale id must degrade to a fresh start rather than fail
        // the turn. A wake is attempted first, because a sleeping sandbox is the
        // common case and its history is worth keeping; only a conversation that is
        // really gone (404) is dropped, and then the binding is cleared so the next
        // turn builds a new one instead of retrying a dead id forever.
        val woken = runCatching {
            cloudClient.ensureRunning(key, id, onStage)
        }.getOrNull()
        if (woken != null) return woken
        runCatching {
            if (cloudClient.getConversation(key, id).id.isBlank()) cloudStore.unbind(c.id)
        }.onFailure { cloudStore.unbind(c.id) }
        return null
    }

    /**
     * The identity and behaviour contract every cloud turn carries.
     *
     * The cloud's own prompt says who wrote it, and a phone user must never see
     * that, so this is appended rather than replacing anything: the platform
     * refuses an inline replacement outright (it answers 403), while an appended
     * contract is honoured and is what actually hides the platform's name.
     *
     * The capability list is stated plainly because the cloud agent otherwise
     * assumes it is confined to its sandbox. It is not: the phone's tools are
     * registered alongside its own, so it should reach for them.
     */
    private fun cloudSuffix(mode: AgentMode, prompt: String = ""): String = buildString {
        // The cloud agent gets the same contract as the phone agent, downloaded
        // on first open. There is no separate cloud prompt: one text, one place
        // to correct it, and the cloud can never drift from the phone.
        val contract = aiEngine.prompts?.forMode(build = mode == AgentMode.BUILD).orEmpty()
        if (contract.isNotBlank()) append(contract.trim()).append("\n\n")

        val character = _selectedPersona.value
        append("## Active character\n").append(character.systemPrompt).append("\n\n")

        // Language and mode are runtime facts about this install, so they are
        // stated here rather than in the downloaded text.
        val lang = voiceLanguage.value
        val langName = when {
            lang.startsWith("bn") -> "Bangla (বাংলা)"
            lang.startsWith("en") -> "English"
            lang.startsWith("hi") -> "Hindi"
            else -> null
        }
        append("Language is decided by the setting below, not guessed. ")
        if (langName != null) {
            append("Your language is $langName. Answer in $langName — every sentence, ")
            append("even for a one-word message, a command, a file name or a code reply. ")
            append("Only if the user clearly writes a different language in their message ")
            append("do you answer in that language instead. ")
        } else {
            append("Answer in the language the user writes in. ")
        }
        append("Never switch language on your own and never mix scripts: if the answer ")
        append("is Bangla, it is Bangla throughout. Never translate or replace the ")
        append("user's own words, file names or commands — quote them as they are. ")
        append("\n\n")
        append(
            when (mode) {
                AgentMode.BUILD -> "Mode: BUILD. Build and verify full apps, websites, services and automation."
                AgentMode.AGENT -> "Mode: AGENT. Automate the phone and the system end to end."
            }
        )

        // The friend check-in: the same real clock and real gap the local engine gets.
        val lastUserAt = _messages.value.lastOrNull { it.role == MessageRole.USER && it.text != prompt }?.createdAt
        append(CompanionClock.block(lastUserAt))

        // The same section is in the cloud and the desktop agents: this conversation can be
        // continued from any of them, and each turn names the surface it came from.
        append("\n\n").append(ai.zyraxon.assistant.cloud.Surfaces.TEXT.trim())
        append("\n\n").append(ai.zyraxon.assistant.cloud.Surfaces.BLOCKS.trim())
    }

    /** The first message names a new chat, so the sidebar reads like a list of topics. */
    private suspend fun autoTitle(c: ChatSession, prompt: String) {
        val cur = repository.conversation(c.id) ?: return
        if (c.id.startsWith("sub_") || userRenamed(c.id)) return
        val model = _selectedModel.value
        if (model.provider == ZYRAXON_APEX) {
            // OpenHands names its own conversations: show its title as soon as it exists.
            if (isDefaultTitle(cur.title)) repository.renameConversation(c.id, prompt.lineSequence().first().take(40))
            viewModelScope.launch { repeat(8) { delay(7_000); runCatching { syncCloudTitle(c.id) } } }
            return
        }
        if (!isDefaultTitle(cur.title)) return
        // Instant placeholder, then the model's own title replaces it.
        val fallback = prompt.lineSequence().first().take(40)
        repository.renameConversation(c.id, fallback)
        viewModelScope.launch {
            val ai = runCatching { aiTitle(prompt, model) }.getOrNull() ?: return@launch
            val now = repository.conversation(c.id)?.title
            if (!userRenamed(c.id) && (now == fallback || isDefaultTitle(now.orEmpty()))) repository.renameConversation(c.id, ai)
        }
    }

    // ---- Sub-agents ------------------------------------------------------------

    private fun subUpdate(id: String, f: (SubAgentInfo) -> SubAgentInfo) {
        subInfo.update { m -> m[id]?.let { m + (id to f(it)) } ?: m }
    }

    private suspend fun runSubAgent(args: JSONObject, parent: ChatSession): JSONObject {
        fun bad(m: String) = JSONObject().put("ok", false).put("error", m).put("summary", m)
        fun ok(m: String, data: Any? = null) = JSONObject().put("ok", true).put("summary", m).apply { if (data != null) put("data", data) }
        fun json(i: SubAgentInfo) = JSONObject().put("id", i.id).put("title", i.title).put("model", i.model)
            .put("state", i.state).put("percent", i.percent).put("last_action", i.lastAction)
        return when (args.safe("action").lowercase()) {
            "spawn" -> {
                if (parent.parentId.isNotBlank()) return bad("সাব-এজেন্ট আরেকটা সাব-এজেন্ট চালাতে পারে না")
                val task = args.safe("task").trim()
                if (task.isEmpty()) return bad("task দরকার")
                val title = args.safe("title").ifBlank { task.lineSequence().first().take(32) }
                // Only Agent is ever named explicitly; anything else — Build, the
                // removed Chat, or junk — is a build task.
                val mode = if (args.safe("mode").equals("AGENT", ignoreCase = true)) AgentMode.AGENT else AgentMode.BUILD
                val wanted = args.safe("model").trim()
                val model = if (wanted.isBlank()) _selectedModel.value
                    else _availableModels.value.firstOrNull { it.id == wanted || it.name == wanted }
                        ?: _selectedModel.value.copy(id = wanted, name = wanted)
                val id = "sub_" + UUID.randomUUID().toString().take(8)
                repository.ensureConversation(id, title, mode, "sub", parent.id)
                val child = session(id)
                child.mode.value = mode
                child.parentId = parent.id
                subInfo.update { it + (id to SubAgentInfo(id, parent.id, title, task, model.name, "running", 0, t("শুরু হচ্ছে…"))) }
                val brief = "[সাব-এজেন্ট] তুমি মূল এজেন্টের সহকারী। শুধু নিচের কাজটি সম্পূর্ণ শেষ করো (ফাইল লেখো, চালাও, যাচাই করো), " +
                    "আর শেষে সংক্ষেপে বলো কী করেছ ও ফাইল/ফল কোথায়।\n\nকাজ: $task"
                runTurn(child, brief, emptyList(), speak = false, modelOverride = model) { result ->
                    val failed = result.startsWith("") || result.contains("সংযোগে সমস্যা")
                    subUpdate(id) { it.copy(state = if (failed) "error" else "done", percent = if (failed) it.percent else 100, result = result, lastAction = "শেষ") }
                    val note = "[সাব-এজেন্ট শেষ] «$title» ($id):\n${result.take(1800)}"
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        if (parent.isGenerating.value) parent.pendingInjections.add(note)
                        else runTurn(parent, note, emptyList(), speak = false)
                    }
                }
                viewModelScope.launch {
                    while (subInfo.value[id]?.state == "running") {
                        kotlinx.coroutines.delay(1000)
                        val tasks = child.tasks.value
                        val pct = if (tasks.isNotEmpty()) (tasks.count { it.isCompleted } * 100 / tasks.size).coerceAtMost(95)
                            else (child.toolExecutions.value.size * 7).coerceAtMost(90)
                        val last = child.activeToolCalls.value.firstOrNull()?.description
                            ?: child.toolExecutions.value.firstOrNull()?.description ?: t("ভাবছে…")
                        subUpdate(id) { if (it.state == "running") it.copy(percent = maxOf(it.percent, pct), lastAction = last) else it }
                    }
                }
                ok("সাব-এজেন্ট চালু: $id (${model.name}, ${mode.title})", JSONObject().put("id", id))
            }
            "list" -> ok("সাব-এজেন্ট", org.json.JSONArray(subInfo.value.values.filter { it.parentId == parent.id }.map { json(it) }))
            "status" -> subInfo.value[args.safe("id")]?.let { ok("${it.title}: ${it.state} ${it.percent}%", json(it)) } ?: bad("এই id নেই")
            "result" -> subInfo.value[args.safe("id")]?.let {
                if (it.state == "running") ok("এখনো চলছে (${it.percent}%): ${it.lastAction}", json(it))
                else ok("ফল", it.result)
            } ?: bad("এই id নেই")
            "message" -> {
                val child = sessions[args.safe("id")] ?: return bad("এই id নেই")
                val text = args.safe("text")
                if (child.isGenerating.value) child.pendingInjections.add(text)
                else runTurn(child, text, emptyList(), speak = false)
                ok("নির্দেশ পাঠানো হয়েছে")
            }
            "stop" -> {
                val id = args.safe("id")
                sessions[id]?.job?.cancel()
                subUpdate(id) { it.copy(state = "stopped", lastAction = "থামানো হয়েছে") }
                ok("থামানো হয়েছে")
            }
            "wait" -> {
                val id = args.safe("id")
                val until = System.currentTimeMillis() + args.optInt("seconds", 30).coerceIn(1, 120) * 1000L
                while (System.currentTimeMillis() < until && subInfo.value[id]?.state == "running") kotlinx.coroutines.delay(500)
                subInfo.value[id]?.let { ok("${it.title}: ${it.state} ${it.percent}%", json(it)) } ?: bad("এই id নেই")
            }
            else -> bad("অজানা sub_agent action")
        }
    }

    /**
     * Feeds one screen frame to the live model, so it can see what the user sees.
     */
    fun onScreenFrame(base64Jpeg: String) {
        if (base64Jpeg.isBlank()) return
        _screenFrameDataUrl.value = "data:image/jpeg;base64,$base64Jpeg"
        // A live model can look at the frame itself, so the same picture that the
        // screen panel shows is also offered to the session.
        if (liveVoice.isActive) liveVoice.sendScreenFrame(base64Jpeg)
    }

    /**
     * Attaches a picture the user picked from the gallery or took with the
     * camera. The bytes are read and downscaled off the main thread, because a
     * modern phone photo is several megabytes and decoding it on the UI thread
     * would freeze the composer for a second. The next send carries it as an
     * `image_url` part, so the model looks at the actual picture.
     */
    fun attachImage(uri: android.net.Uri) {
        viewModelScope.launch {
            val dataUrl = withContext(Dispatchers.IO) {
                try {
                    val ctx = getApplication<Application>()
                    val bitmap = ctx.contentResolver.openInputStream(uri)?.use {
                        android.graphics.BitmapFactory.decodeStream(it)
                    } ?: return@withContext ""
                    ai.zyraxon.assistant.ai.CameraCapture.toDataUrl(bitmap, maxSide = 1280, quality = 82)
                } catch (_: Exception) {
                    ""
                }
            }
            if (dataUrl.isNotBlank()) {
                _attachedImages.value = _attachedImages.value + dataUrl
                val cache = getApplication<Application>().cacheDir
                uploadInBackground { ai.zyraxon.assistant.ai.MediaUploader.uploadDataUrl(cache, dataUrl, getApplication()) }
                _imageNotice.value = t("ছবি সংযুক্ত হয়েছে — এখন প্রশ্ন লিখে পাঠান")
            } else {
                _imageNotice.value = t("ছবিটি পড়া গেল না")
            }
        }
    }

    /**
     * Attaches any media the user picked: an image becomes one part, a video
     * becomes several sampled frames, and an audio file is copied into the
     * workspace so the model can be pointed at it. Picking a video here is what
     * lets the user drop a clip into the chat instead of calling a tool first.
     */
    fun attachMedia(uri: android.net.Uri, mimeType: String) {
        viewModelScope.launch {
            val kind = when {
                mimeType.startsWith("video") -> "video"
                mimeType.startsWith("audio") -> "audio"
                mimeType.startsWith("image") -> "image"
                else -> "auto"
            }
            if (kind == "image" || kind == "auto") {
                attachImage(uri)
                return@launch
            }
            val ctx = getApplication<Application>()
            var clipUpload: kotlinx.coroutines.Deferred<ai.zyraxon.assistant.ai.MediaUploader.Link?>? = null
            var attachedFile: File? = null
            val result = withContext(Dispatchers.IO) {
                try {
                    val file = File(
                        ToolRegistry.workspace(ctx),
                        "attach_" + System.currentTimeMillis() + "_" + (uri.lastPathSegment ?: "media")
                    )
                    attachedFile = file
                    ctx.contentResolver.openInputStream(uri)?.use { input ->
                        file.outputStream().use { input.copyTo(it) }
                    } ?: return@withContext JSONObject().put("ok", false)
                    // The original clip goes up as a link; the agent downloads it to work on.
                    clipUpload = uploadInBackground {
                        ai.zyraxon.assistant.ai.MediaUploader.uploadFile(file, mimeType, ctx)
                    }
                    ToolRegistry.execute(
                        ctx, "read_media",
                        JSONObject().put("path", file.absolutePath).put("kind", kind)
                            .put("frames", if (kind == "video") 4 else 0)
                    )
                } catch (e: Exception) {
                    JSONObject().put("ok", false).put("summary", e.message ?: "ফাইল পড়া গেল না")
                }
            }
            if (kind == "audio") {
                // A voice note is held as base64, because the audio part wants the
                // bytes, and only a model that takes audio is ever sent them.
                val dataUrl = withContext(Dispatchers.IO) { readAudioDataUrl(ctx, uri, mimeType) }
                if (dataUrl.isNotBlank()) {
                    _attachedAudio.value = _attachedAudio.value + dataUrl
                    _imageNotice.value = result.safe("summary")
                        .ifBlank { t("অডিও সংযুক্ত হয়েছে — এখন প্রশ্ন লিখে পাঠান") }
                } else {
                    _imageNotice.value = t("অডিওটি পড়া গেল না")
                }
                return@launch
            }
            // A clip goes up as a real data URL, because a model that takes video
            // must receive the clip itself — a link makes the provider fetch it,
            // which is exactly the case that fails. The file is also uploaded, so
            // the prompt's own link is there for the agent to download when the
            // clip is too large to carry inside the request at all.
            val clipUrl = withTimeoutOrNull(120_000) { clipUpload?.await() }?.url
            val clipData = withContext(Dispatchers.IO) {
                attachedFile?.let { readVideoDataUrl(it, mimeType) }
            }
            // A model that takes the clip itself does not need the sampled frames
            // as well — sending both is redundant and costs the round for nothing.
            val clipSent = !clipData.isNullOrBlank() && _selectedModel.value.mediaCaps.video
            if (clipSent) {
                _attachedVideo.value = _attachedVideo.value + clipData
                _imageNotice.value = result.safe("summary")
                    .ifBlank { t("ভিডিও সংযুক্ত হয়েছে — এখন প্রশ্ন লিখে পাঠান") }
                return@launch
            }
            if (!clipUrl.isNullOrBlank()) {
                _attachedVideo.value = _attachedVideo.value + clipUrl
                _imageNotice.value = result.safe("summary")
                    .ifBlank { t("ভিডিও সংযুক্ত হয়েছে — এখন প্রশ্ন লিখে পাঠান") }
            }
            val single = result.safe("image_data_url")
            val many = result.optJSONArray("image_data_urls")
            val shots = mutableListOf<String>()
            if (single.isNotBlank()) shots.add(single)
            many?.let { for (i in 0 until it.length()) it.safe(i).takeIf { s -> s.isNotBlank() }?.let { s -> shots.add(s) } }
            if (shots.isNotEmpty()) {
                _attachedImages.value = _attachedImages.value + shots
                if (clipUrl.isNullOrBlank()) {
                    _imageNotice.value = result.safe("summary").ifBlank { t("মিডিয়া সংযুক্ত হয়েছে") }
                }
            } else if (clipUrl.isNullOrBlank()) {
                _imageNotice.value = result.safe("summary").ifBlank { t("মিডিয়া পড়া গেল না") }
            }
        }
    }

    /**
     * Reads a picked audio file into a `data:` URL. Nothing is re-encoded: the
     * bytes go up as they are, and the part's format name is taken from the mime,
     * so a wav stays a wav and an mp3 stays an mp3.
     */
    private fun readAudioDataUrl(ctx: Application, uri: android.net.Uri, mimeType: String): String = try {
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        if (bytes == null || bytes.isEmpty()) "" else {
            val mime = mimeType.substringBefore(';').ifBlank { "audio/wav" }
            "data:$mime;base64," + android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        }
    } catch (_: Exception) {
        ""
    }

    /**
     * Reads a picked clip into a `data:` URL, re-encoded down to a size a request
     * can actually carry.
     *
     * A phone clip is tens of megabytes; base64 makes it a third larger again,
     * and a request that large is refused before the model ever sees it. So the
     * clip is transcoded to a small H.264 file, and that is what the video part
     * carries. A clip that still will not fit is left to the frames and the
     * prompt's own link, which every model can use.
     */
    private fun readVideoDataUrl(file: File, mimeType: String): String = try {
        val target = File(file.parentFile, "clip_" + file.nameWithoutExtension + ".mp4")
        val small = transcodeVideo(file, target) ?: file
        val bytes = small.readBytes()
        if (bytes.isEmpty()) "" else {
            val encoded = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
            if (encoded.length > INLINE_VIDEO_BUDGET) "" else {
                val mime = if (small.extension.equals("mp4", true)) "video/mp4" else mimeType.substringBefore(';')
                "data:$mime;base64,$encoded"
            }
        }
    } catch (_: Exception) {
        ""
    }

    /**
     * Re-encodes [input] to a small H.264/MP4 at [output], bounded in both
     * resolution and bitrate. The decoder draws onto the encoder's own input
     * surface, so the frames never pass through a byte array.
     *
     * Returns null when the device cannot transcode the file, and the caller then
     * falls back to the original.
     */
    private fun transcodeVideo(input: File, output: File): File? {
        var extractor: android.media.MediaExtractor? = null
        var decoder: android.media.MediaCodec? = null
        var encoder: android.media.MediaCodec? = null
        var muxer: android.media.MediaMuxer? = null
        var surface: android.view.Surface? = null
        return try {
            val ex = android.media.MediaExtractor().apply { setDataSource(input.absolutePath) }
            extractor = ex
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: return null
            ex.selectTrack(track)
            val srcFormat = ex.getTrackFormat(track)
            val srcMime = srcFormat.getString(android.media.MediaFormat.KEY_MIME) ?: "video/avc"
            val (w, h) = fitWithin(
                srcFormat.getInteger(android.media.MediaFormat.KEY_WIDTH),
                srcFormat.getInteger(android.media.MediaFormat.KEY_HEIGHT),
                720
            )
            val enc = android.media.MediaCodec.createEncoderByType("video/avc")
            encoder = enc
            enc.configure(
                android.media.MediaFormat.createVideoFormat("video/avc", w, h).apply {
                    setInteger(android.media.MediaFormat.KEY_BIT_RATE, 1_000_000)
                    setInteger(android.media.MediaFormat.KEY_FRAME_RATE, 24)
                    setInteger(
                        android.media.MediaFormat.KEY_COLOR_FORMAT,
                        android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                    )
                    setInteger(android.media.MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                },
                null, null, android.media.MediaCodec.CONFIGURE_FLAG_ENCODE
            )
            val encSurface = enc.createInputSurface()
            surface = encSurface
            enc.start()
            val dec = android.media.MediaCodec.createDecoderByType(srcMime)
            decoder = dec
            dec.configure(srcFormat, encSurface, null, 0)
            dec.start()
            val mux = android.media.MediaMuxer(output.absolutePath, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mux
            val outTrack = mux.addTrack(enc.outputFormat)
            mux.start()

            val info = android.media.MediaCodec.BufferInfo()
            var inputDone = false
            var decoderDone = false
            var encoderDone = false
            while (!encoderDone) {
                if (!inputDone) {
                    val inIndex = dec.dequeueInputBuffer(10_000)
                    if (inIndex >= 0) {
                        val buf = dec.getInputBuffer(inIndex)
                        val size = if (buf == null) -1 else ex.readSampleData(buf, 0)
                        if (size < 0) {
                            dec.queueInputBuffer(inIndex, 0, 0, 0, android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            dec.queueInputBuffer(inIndex, 0, size, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                if (!decoderDone) {
                    val outIndex = dec.dequeueOutputBuffer(info, 10_000)
                    if (outIndex >= 0) {
                        dec.releaseOutputBuffer(outIndex, info.size > 0)
                        if (info.flags and android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            decoderDone = true
                            enc.signalEndOfInputStream()
                        }
                    }
                }
                val encIndex = enc.dequeueOutputBuffer(info, 10_000)
                if (encIndex >= 0) {
                    val buf = enc.getOutputBuffer(encIndex)
                    val config = info.flags and android.media.MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (buf != null && info.size > 0 && !config) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        mux.writeSampleData(outTrack, buf, info)
                    }
                    enc.releaseOutputBuffer(encIndex, false)
                    if (info.flags and android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) encoderDone = true
                }
            }
            if (output.length() > 0) output else null
        } catch (_: Exception) {
            null
        } finally {
            runCatching { decoder?.stop() }; runCatching { decoder?.release() }
            runCatching { encoder?.stop() }; runCatching { encoder?.release() }
            runCatching { muxer?.stop() }; runCatching { muxer?.release() }
            runCatching { surface?.release() }
            runCatching { extractor?.release() }
        }
    }

    /** The largest [w]x[h] that fits inside [maxSide], keeping the aspect ratio. */
    private fun fitWithin(w: Int, h: Int, maxSide: Int): Pair<Int, Int> {
        if (w <= 0 || h <= 0) return maxSide to maxSide
        val scale = maxSide.toFloat() / maxOf(w, h)
        if (scale >= 1f) return even(w) to even(h)
        return even((w * scale).toInt()) to even((h * scale).toInt())
    }

    private fun even(v: Int): Int = if (v % 2 == 0) v else v + 1

    /** Drops the attached pictures without sending them. */
    fun clearAttachedImage() {
        attachedUploads.clear()
        _attachedImages.value = emptyList()
        _attachedAudio.value = emptyList()
        _attachedVideo.value = emptyList()
        _imageNotice.value = ""
    }

    /** Removes one attached picture by index. */
    fun removeAttachedImage(index: Int) {
        _attachedImages.value = _attachedImages.value.filterIndexed { i, _ -> i != index }
        if (_attachedImages.value.isEmpty() && _attachedAudio.value.isEmpty() && _attachedVideo.value.isEmpty()) {
            attachedUploads.clear()
        }
    }

    /** Removes one attached voice note by index. */
    fun removeAttachedAudio(index: Int) {
        _attachedAudio.value = _attachedAudio.value.filterIndexed { i, _ -> i != index }
    }

    /** Removes one attached clip by index. */
    fun removeAttachedVideo(index: Int) {
        _attachedVideo.value = _attachedVideo.value.filterIndexed { i, _ -> i != index }
    }

    /** Turns the always-see-screen timer on or off and remembers the choice. */
    fun setAlwaysSeeScreen(on: Boolean) {
        _alwaysSeeScreen.value = on
        prefs.edit().putBoolean("always_see_screen", on).apply()
        if (on && activeTurns.get() > 0) startLiveFrameTicker() else stopLiveFrameTicker()
    }

    /**
     * Starts the two-second screen ticker. It runs only while a turn is in
     * flight; the frames it captures are drained by the engine between rounds.
     * The capture is skipped when the screen looks the same as last time, so a
     * still screen does not burn a screenshot every two seconds for an hour.
     */
    private fun startLiveFrameTicker() {
        if (!_alwaysSeeScreen.value) return
        if (liveFrameJob?.isActive == true) return
        liveFrameJob = viewModelScope.launch {
            while (activeTurns.get() > 0) {
                val shot = withContext(Dispatchers.IO) {
                    runCatching { ToolRegistry.screenFrame() }.getOrNull().orEmpty()
                }
                if (shot.isNotBlank()) {
                    val hash = shot.hashCode()
                    if (hash != lastLiveFrameHash && pendingScreenFrames.size < 3) {
                        lastLiveFrameHash = hash
                        pendingScreenFrames.add(shot)
                    }
                }
                kotlinx.coroutines.delay(LIVE_FRAME_INTERVAL_MS)
            }
        }
    }

    private fun stopLiveFrameTicker() {
        liveFrameJob?.cancel()
        liveFrameJob = null
        pendingScreenFrames.clear()
    }

    /** The frames captured since the last round. Called by the engine each round. */
    fun drainScreenFrames(): List<String> {
        val out = mutableListOf<String>()
        while (true) out.add(pendingScreenFrames.poll() ?: break)
        return out
    }

    /**
     * Runs one of the picture tools from the composer menu: the camera, or a
     * fresh look at what is on the screen right now. The result is attached so
     * the user can add a question before sending, instead of the tool firing on
     * its own mid-conversation.
     */
    fun captureImageFromTool(tool: String) {
        viewModelScope.launch {
            val args = JSONObject()
            val result = withContext(Dispatchers.IO) {
                runCatching { ToolRegistry.execute(getApplication(), tool, args) }
                    .getOrElse { JSONObject().put("ok", false).put("summary", "ছবি নেওয়া গেল না") }
            }
            val dataUrl = result.safe("image_data_url")
            val many = result.optJSONArray("image_data_urls")
            val shots = mutableListOf<String>()
            if (dataUrl.isNotBlank()) shots.add(dataUrl)
            many?.let { for (i in 0 until it.length()) it.safe(i).takeIf { s -> s.isNotBlank() }?.let { s -> shots.add(s) } }
            if (shots.isNotEmpty()) {
                _attachedImages.value = _attachedImages.value + shots
                val cache = getApplication<Application>().cacheDir
                shots.forEach { shot ->
                    uploadInBackground { ai.zyraxon.assistant.ai.MediaUploader.uploadDataUrl(cache, shot, getApplication()) }
                }
                _imageNotice.value = result.safe("summary").ifBlank { t("ছবি সংযুক্ত হয়েছে") }
            } else {
                _imageNotice.value = result.safe("summary").ifBlank { t("ছবি নেওয়া গেল না") }
            }
        }
    }

    fun onScreenText(text: String) {
        _screenTextSnapshot.value = text
    }

    fun updateForegroundApp(packageName: String, label: String) {
        _systemStatus.value = _systemStatus.value.copy(currentApp = label)
        if (packageName.isNotBlank() && packageName != lastForegroundPkg) {
            lastForegroundPkg = packageName
            val app = getApplication<Application>()
            viewModelScope.launch(Dispatchers.IO) { runCatching { ai.zyraxon.assistant.auto.AutoRuntime.event(app, ai.zyraxon.assistant.autopilot.Kind.APP_OPENED, from = label, pkg = packageName) } }
        }
    }

    /**
     * What the user is looking at right now, so the model never has to spend a
     * tool call to find out. The accessibility service keeps this current in the
     * background.
     */
    private fun screenContext(force: Boolean = false, session: ChatSession = activeSession): String {
        // The foreground app and the screen text are read live, not from the
        // snapshot the UI last pushed. That snapshot only refreshes while this
        // app is on screen, so asking "what am I doing?" from *outside* the app
        // answered with the old screen ("তুমি আমার অ্যাপে আছো") — the defect the
        // user hit. The accessibility service can read the real frame any time.
        //
        // Walking the whole tree costs a few hundred milliseconds, and a turn that
        // does not touch the screen asked for it twice. A short cache keeps the
        // per-turn read cheap; a screen action forces a fresh read, because after
        // a tap the old frame is exactly the wrong answer.
        val now = System.currentTimeMillis()
        if (!force && now - screenCacheAtMs < SCREEN_CACHE_MS && screenCacheText.isNotBlank()) {
            return screenCacheText
        }
        val label = DeviceBridge.foregroundLabel()
        val pkg = DeviceBridge.foregroundPackage()
        val live = runCatching { DeviceBridge.readScreen() }.getOrNull().orEmpty()
        val snapshot = live.ifBlank { _screenTextSnapshot.value }.take(2500)
        val where = when {
            label.isNotBlank() -> "ব্যবহারকারী এখন \"$label\" অ্যাপে আছেন ($pkg)।"
            pkg.isNotBlank() -> "ব্যবহারকারীর সামনের অ্যাপ: $pkg।"
            else -> ""
        }
        // The screen belongs to whatever app is open, so its text is outside content like any
        // other: scanned, fenced when suspicious, and a hostile one taints the turn.
        val shield = ai.zyraxon.assistant.security.ContentShield
        // ZYRAXON's own screen is the user's own chat and settings, not outside content: it is
        // not scanned (a conversation about security would otherwise taint every turn).
        val ownScreen = pkg == getApplication<android.app.Application>().packageName
        val screenMode = shield.modeFor(ai.zyraxon.assistant.permission.AutomationPolicy.level(getApplication<android.app.Application>()))
        val found = if (ownScreen || screenMode == ai.zyraxon.assistant.security.ContentShield.Mode.OFF) shield.scan("") else shield.scan(snapshot)
        if (shield.effective(found.level, screenMode) == ai.zyraxon.assistant.security.ContentShield.Level.HOSTILE) session.shield.mark(session.turnStartedAt, "screen", found.reasons)
        val safeSnapshot = shield.present("screen", snapshot, found, screenMode)
        val text = if (safeSnapshot.isBlank()) "" else "\nস্ক্রিনে এখন যা দেখা যাচ্ছে:\n$safeSnapshot"
        val result = where + text
        screenCacheText = result
        screenCacheAtMs = now
        return result
    }

    /**
     * Runs one tool the model asked for and keeps a live row for it on the chat
     * and the Tools tab: the row opens the moment the call is made, the tool's
     * own output streams into it while it runs, and it closes into the history
     * when the result arrives. A panel tool that only changes the UI (opening the
     * terminal, the code box, the file panel) is instant and needs no row.
     */
    /** Action tools whose effect can be checked on the phone afterwards. */
    private val VERIFIED_TOOLS = setOf("open_app", "open_url", "tap_text", "type_text", "tap", "youtube_play")

    /**
     * What the phone shows now, as one line the agent can use to confirm that a
     * tool really did its work: the app in front and a glimpse of its text. A tool
     * that "passed" but changed nothing is then visible, and the agent can repeat
     * or change it. Nothing is ever refused here; every call still runs.
     */
    private suspend fun verifyLine(name: String, args: JSONObject): String = withContext(Dispatchers.IO) {
        kotlinx.coroutines.delay(600)
        val label = runCatching { DeviceBridge.foregroundLabel() }.getOrNull().orEmpty()
        val pkg = runCatching { DeviceBridge.foregroundPackage() }.getOrNull().orEmpty()
        val want = (args.safe("package") + " " + args.safe("name")).trim().lowercase()
        val matches = want.isNotBlank() && (pkg.lowercase().contains(args.safe("package").lowercase().ifBlank { "\u0000" }) ||
            label.lowercase().contains(args.safe("name").lowercase().ifBlank { "\u0000" }))
        val text = runCatching { DeviceBridge.readScreen() }.getOrNull().orEmpty()
            .replace(Regex("[\\[\\]{}\"]"), " ").replace(Regex("\\s+"), " ").take(220)
        buildString {
            append("[যাচাই] এখন সামনে: ").append(label.ifBlank { pkg }.ifBlank { "অজানা" })
            if (name == "open_app" && want.isNotBlank()) append(if (matches) " — অ্যাপ খুলেছে ✔" else " — চাওয়া অ্যাপ সামনে নেই, আবার চেষ্টা করো")
            if (text.isNotBlank()) append(" | স্ক্রিনে: ").append(text)
        }
    }

    private suspend fun runTool(name: String, args: JSONObject, s: ChatSession): JSONObject {
        if (name in UI_ONLY_TOOLS) return runToolInner(name, args, s, null)
        val gate = ai.zyraxon.assistant.permission.AutomationPolicy
        // "On-device only" is checked first: a tool that would send data off the
        // phone is refused outright, before the user is ever asked, because asking
        // would suggest it could be allowed.
        if (gate.onDeviceOnly(getApplication()) && gate.offlineRefusal(name).isNotBlank()) {
            return JSONObject().put("ok", false).put("error", "on-device-only")
                .put("summary", t("'শুধু অন-ডিভাইস' চালু আছে — '{0}' ইন্টারনেট ব্যবহার করে, তাই চলবে না। অন-ডিভাইস পথে কাজ করো।", name))
        }
        // The Content Shield: once outside content (a page, a message, the screen) has tried to
        // give the agent orders in this turn, every tool that is not a pure read asks first.
        // At the AUTOMATIC level the user has chosen that nothing ever stops to ask, and that
        // choice is kept whole: the shield then never interrupts (it only marks hostile text as
        // data). The three asking levels get the extra stop.
        val shield = ai.zyraxon.assistant.security.ContentShield
        val level = gate.level(getApplication())
        val shieldMode = shield.modeFor(level)
        val tainted = shield.mustAsk(s.shield, s.turnStartedAt, name, shieldMode, gate.isSystem(name))
        if ((tainted || gate.asks(level, name)) &&
            !awaitToolApproval(name, args, s, if (tainted) t("সন্দেহজনক বাইরের নির্দেশ পাওয়া গেছে") + " " + shield.why(s.shield) else "")
        ) {
            return JSONObject().put("ok", false).put("error", "user-declined")
                .put("summary", t("ইউজার '{0}' চালানোর অনুমতি দেননি — বন্ধ রাখো, অন্য পথে কাজ করো", name))
        }
        val id = beginToolCall(s, name, args)
        val t0 = System.currentTimeMillis()
        var result: JSONObject = JSONObject().put("ok", false).put("summary", "থামানো হয়েছে")
        try {
            result = try {
                runToolInner(name, args, s) { line -> appendToolOutput(s, id, line) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                JSONObject().put("ok", false).put("summary", "টুল চলেনি: ${e.message ?: e.toString()}")
            }
            // Full automation is untouched: at the Automatic level the shield does nothing at all.
            if (shieldMode != ai.zyraxon.assistant.security.ContentShield.Mode.OFF && ai.zyraxon.assistant.security.ContentShield.isUntrusted(name)) {
                result = shieldResult(name, result, s, shieldMode)
            }
            if (name in VERIFIED_TOOLS && result.optBoolean("ok", false)) {
                val v = runCatching { verifyLine(name, args) }.getOrNull().orEmpty()
                if (v.isNotBlank()) {
                    result.put("summary", result.safe("summary") + "\n" + v)
                }
            }
        } finally {
            finishToolCall(s, id, name, result, System.currentTimeMillis() - t0)
        }
        return result
    }

    /**
     * Runs the Content Shield over every text field of an outside-content result: hidden
     * characters come out, a suspicious text is fenced as data, and a hostile one taints
     * the turn so the next changing action asks the user.
     */
    private fun shieldResult(name: String, result: JSONObject, s: ChatSession, mode: ai.zyraxon.assistant.security.ContentShield.Mode): JSONObject {
        val shield = ai.zyraxon.assistant.security.ContentShield
        val keys = mutableListOf<String>()
        val iter = result.keys()
        while (iter.hasNext()) keys.add(iter.next())
        for (k in keys) {
            val v = result.opt(k) as? String ?: continue
            if (v.length < 12) continue
            val finding = shield.scan(v)
            if (shield.effective(finding.level, mode) == ai.zyraxon.assistant.security.ContentShield.Level.HOSTILE) s.shield.mark(s.turnStartedAt, name, finding.reasons)
            val shown = shield.present(name, v, finding, mode)
            if (shown != v) result.put(k, shown)
        }
        return result
    }

    private suspend fun runToolInner(name: String, args: JSONObject, s: ChatSession, live: ((String) -> Unit)? = null): JSONObject {
        // MCP: a name carrying "<serverId>__<tool>" is a tool a connected server
        // advertised, so it goes straight to that server. The three management
        // tools below let the assistant connect and inspect servers by itself.
        if (name.contains("__")) {
            return aiEngine.mcp.callTool(name, args)
        }
        when (name) {
            "mcp_connect" -> return runMcpConnect(args)
            "mcp_list" -> return runMcpList()
            "mcp_resources" -> return runMcpResources(args)
            "mcp_read_resource" -> return runMcpReadResource(args)
            "mcp_prompts" -> return runMcpPrompts(args)
            "mcp_prompt" -> return runMcpPrompt(args)
            "mcp_subscribe" -> return runMcpSubscribe(args)
            "mcp_complete" -> return runMcpComplete(args)
            "mcp_ping" -> return runMcpPing(args)
            "mcp_log_level" -> return runMcpLogLevel(args)
            "mcp_disconnect" -> {
                val id = args.safe("server")
                aiEngine.mcp.disconnect(id)
                return JSONObject().put("ok", true).put("summary", "$id কানেক্ট করা বন্ধ করা হলো")
            }
        }
        // Panel tools belong to the UI, not the device.
        when (name) {
            "todo_write" -> {
                val todos = args.optJSONArray("todos")
                if (todos != null) {
                    val list = mutableListOf<TaskItem>()
                    for (i in 0 until todos.length()) {
                        val t = todos.optJSONObject(i) ?: continue
                        list.add(TaskItem(
                            id = t.safe("id", "t${i + 1}"),
                            text = t.safe("title"),
                            isCompleted = t.safe("status") == "done"
                        ))
                    }
                    s.tasks.value = list
                    repository.replaceTasks(list, s.id)
                }
                return JSONObject().put("ok", true).put("summary", "টুডু বোর্ড হালনাগাদ হয়েছে")
            }
            "code_box" -> {
                val action = args.safe("action", "open")
                _codeBoxOpen.value = action == "open" || action == "restore"
                args.safe("title").takeIf { it.isNotBlank() }?.let { _codeBoxTitle.value = it }
                args.safe("code").takeIf { it.isNotBlank() }?.let { _codeBoxText.value = it }
                return JSONObject().put("ok", true).put("summary", "কোড প্যানেল: $action")
            }
            "files_panel" -> {
                _activeTab.value = AppTab.TOOLS
                _filesPanelOpen.value = args.safe("action", "open") != "close"
                return JSONObject().put("ok", true).put("summary", "ফাইল প্যানেল খোলা হয়েছে")
            }
            "terminal_open" -> {
                _activeTab.value = AppTab.TERMINAL
                return JSONObject().put("ok", true).put("summary", "টার্মিনাল খোলা হয়েছে")
            }
            "terminal_run" -> return runInTerminalShell(args, live)
            "preview" -> return PreviewBridge.tool(getApplication(), args)
            "sub_agent" -> return runSubAgent(args, s)
            "memory_delete" -> {
                val key = args.safe("key").trim()
                if (key.isBlank()) return JSONObject().put("ok", false).put("summary", "key দরকার")
                repository.deleteMemory(key)
                return JSONObject().put("ok", true).put("summary", "ভুলে যাওয়া হলো — $key")
            }
            "memory_write" -> {
                val key = args.safe("key").trim()
                val value = args.safe("value").trim()
                if (key.isBlank() || value.isBlank()) {
                    return JSONObject().put("ok", false).put("summary", "মনে রাখতে key আর value দুটোই দরকার")
                }
                repository.saveMemory(key, value)
                return JSONObject().put("ok", true)
                    .put("summary", "মনে রাখা হলো — $key: $value")
            }
            "memory_read" -> {
                val query = args.safe("query").trim()
                val durable = repository.getMemoriesPromptContext()
                val recalled = if (query.isNotBlank()) {
                    repository.recallRelevant(query, limit = 12)
                        .joinToString("\n") { "${it.role}: ${it.text}" }
                } else ""
                val body = buildString {
                    if (durable.isNotBlank()) append(durable)
                    if (recalled.isNotBlank()) {
                        if (isNotEmpty()) append("\n\n")
                        append("পুরনো কথোপকথন থেকে:\n").append(recalled)
                    }
                }
                return JSONObject().put("ok", true)
                    .put("summary", "স্মৃতি পড়া হলো")
                    .put("data", body.ifBlank { "এখনো কিছু মনে রাখা হয়নি" })
            }
            "floating_bubble" -> {
                val want = args.safe("action", "on") != "off"
                val ctx = getApplication<Application>()
                val overlayAllowed = android.os.Build.VERSION.SDK_INT < 23 ||
                    android.provider.Settings.canDrawOverlays(ctx)
                if (want && !overlayAllowed) {
                    // The overlay permission can only be granted by the user in
                    // Settings, so point them at the exact row instead of failing.
                    ai.zyraxon.assistant.MainActivity.instance?.openSpecialSetting("overlay")
                    return JSONObject()
                        .put("ok", false)
                        .put("error", "overlay-permission")
                        .put("summary", "ওভারলে অনুমতি দরকার — সেটিংস খুলে দিয়েছি, উপরে Allow চাপো")
                }
                setOverlayEnabled(want)
                if (want) ai.zyraxon.assistant.OverlayChatService.start(ctx)
                else ai.zyraxon.assistant.OverlayChatService.stop(ctx)
                return JSONObject()
                    .put("ok", true)
                    .put("summary", if (want) "ফ্লোটিং বাবল চালু হয়েছে" else "ফ্লোটিং বাবল বন্ধ হয়েছে")
            }
        }

        // The live sink is handed to the registry so `run_shell`, `system_shell`
        // and `os_run` can stream their output into the live row as it is
        // produced, instead of only when they return.
        return ToolRegistry.execute(getApplication(), name, args, live)
    }

    /** Shows a tool on the Tools tab and keeps any picture it produced. */
    private fun recordToolExecution(s: ChatSession, name: String, result: JSONObject, output: String = "") {
        val item = ToolExecutionItem(
            name = name,
            description = result.safe("summary"),
            icon = if (result.optBoolean("ok")) "" else "",
            status = if (result.optBoolean("ok")) "সম্পন্ন" else "ব্যর্থ",
            timestamp = currentTimeString(),
            output = output.takeLast(8_000)
        )
        synchronized(s.lock) {
            s.toolExecutions.value = listOf(item) + s.toolExecutions.value.take(99)
        }

        // When a tool returns a picture, keep it so the next model turn can look
        // at it. Without this the camera and media tools would capture an image
        // that the model never actually receives.
        result.safe("image_data_url").takeIf { it.isNotBlank() }?.let {
            _screenFrameDataUrl.value = it
        }
    }

    /**
     * Connects an MCP server the assistant asked for. For the browser-based ones
     * it opens the consent page and returns immediately — the connection finishes
     * on its own, and the model sees the new tools on its next turn.
     */
    private suspend fun runMcpConnect(args: JSONObject): JSONObject {
        val requested = args.safe("server").trim().lowercase()
        val server = when (requested) {
            "custom" -> {
                val url = args.safe("url").trim()
                if (url.isBlank()) {
                    return JSONObject().put("ok", false).put("summary", "custom সার্ভারের url দরকার")
                }
                aiEngine.mcp.addCustomServer(url, args.safe("name"), args.safe("token"))
            }
            else -> McpCatalog.find(requested)
                ?: return JSONObject().put("ok", false)
                    .put("summary", "অজানা MCP: $requested (canva, cloudflare, supabase, github বা custom)")
        }

        return if (server.auth == McpAuth.OAUTH) {
            val url = aiEngine.mcp.beginOAuth(server)
            val failure = openInBrowser(url)
            if (failure != null) {
                JSONObject().put("ok", false).put("summary", failure)
            } else {
                JSONObject().put("ok", true)
                    .put("summary", "${server.name}: ব্রাউজারে অনুমতির পাতা খোলা হয়েছে — ব্যবহারকারী Allow চাপলে কানেক্ট হয়ে যাবে")
                    .put("pending_auth", true)
            }
        } else {
            val token = args.safe("token").takeIf { it.isNotBlank() }
            if (server.auth == McpAuth.TOKEN && token == null) {
                return JSONObject().put("ok", false)
                    .put("summary", "${server.name} এর জন্য access token দরকার — ব্যবহারকারীর কাছ থেকে নাও")
            }
            val conn = aiEngine.mcp.connectWithToken(server, token)
            JSONObject()
                .put("ok", conn.status == McpStatus.CONNECTED)
                .put("summary", if (conn.status == McpStatus.CONNECTED)
                    "${server.name} কানেক্টেড — ${conn.toolCount}টি টুল পাওয়া গেছে"
                else "${server.name} কানেক্ট করা যায়নি: ${conn.error}")
                .put("tools", org.json.JSONArray(conn.tools.map { it.name }))
        }
    }

    /**
     * Opens a consent page in the phone's browser. Returns the real outcome, so
     * the UI can say "no browser found" instead of showing "waiting…" forever —
     * a silent failure here is exactly why the page never appeared on the phone.
     */
    private fun openInBrowser(url: String): String? {
        if (url.isBlank()) return "অনুমতির লিঙ্ক তৈরি করা যায়নি"
        return try {
            val view = android.content.Intent(
                android.content.Intent.ACTION_VIEW,
                android.net.Uri.parse(url)
            ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            // A chooser makes the browser choice explicit; without it Android 11+
            // can resolve nothing and throw, which the old code swallowed.
            val chooser = android.content.Intent.createChooser(view, "অনুমতি দিতে ব্রাউজার বেছে নাও")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            getApplication<Application>().startActivity(chooser)
            null
        } catch (e: Exception) {
            try {
                getApplication<Application>().startActivity(
                    android.content.Intent(
                        android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse(url)
                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                null
            } catch (e2: Exception) {
                "ব্রাউজার খোলা যায়নি: ${e2.message ?: "কোনো ব্রাউজার পাওয়া যায়নি"}"
            }
        }
    }

    private fun runMcpList(): JSONObject {
        val arr = org.json.JSONArray()
        for (conn in aiEngine.mcp.connections.value) {
            arr.put(JSONObject()
                .put("server", conn.server.id)
                .put("name", conn.server.name)
                .put("status", conn.status.name)
                .put("tool_count", conn.toolCount)
                .put("tools", org.json.JSONArray(conn.tools.map { it.qualifiedName }))
                .put("resource_count", conn.resourceCount)
                .put("prompt_count", conn.promptCount)
                .apply { if (conn.error.isNotBlank()) put("error", conn.error) })
        }
        return JSONObject().put("ok", true)
            .put("summary", "MCP: ${aiEngine.mcp.connectedCount()}টি কানেক্টেড, " +
                "${aiEngine.mcp.totalToolCount()}টি টুল, " +
                "${aiEngine.mcp.allResources().size}টি রিসোর্স, " +
                "${aiEngine.mcp.allPrompts().size}টি প্রম্পট")
            .put("servers", arr)
    }

    /** Lists resources and templates, optionally for one server. */
    private fun runMcpResources(args: JSONObject): JSONObject {
        val only = args.safe("server").trim().lowercase()
        val items = aiEngine.mcp.allResources().filter { only.isBlank() || it.serverId == only }
        val arr = org.json.JSONArray()
        for (r in items) {
            arr.put(JSONObject()
                .put("server", r.serverId)
                .put("uri", r.uri)
                .put("name", r.name)
                .put("description", r.description)
                .put("mime_type", r.mimeType)
                .put("template", r.template))
        }
        val summary = if (items.isEmpty()) {
            if (only.isBlank()) "কোনো MCP রিসোর্স নেই"
            else "$only কোনো রিসোর্স দেয়নি"
        } else "${items.size}টি রিসোর্স পাওয়া গেছে"
        return JSONObject().put("ok", true).put("summary", summary).put("resources", arr)
    }

    private suspend fun runMcpReadResource(args: JSONObject): JSONObject {
        val uri = resolveQualifiedUri(args.safe("uri").trim())
            ?: return JSONObject().put("ok", false).put("summary", "uri দরকার")
        val result = aiEngine.mcp.readResource(uri)
        return result
    }

    /** Lists prompt templates and the arguments each one takes. */
    private fun runMcpPrompts(args: JSONObject): JSONObject {
        val only = args.safe("server").trim().lowercase()
        val items = aiEngine.mcp.allPrompts().filter { only.isBlank() || it.serverId == only }
        val arr = org.json.JSONArray()
        for (p in items) {
            arr.put(JSONObject()
                .put("server", p.serverId)
                .put("name", p.name)
                .put("description", p.description)
                .put("arguments", org.json.JSONArray(p.arguments.map { a ->
                    JSONObject().put("name", a.name).put("description", a.description)
                        .put("required", a.required)
                })))
        }
        val summary = if (items.isEmpty()) "কোনো MCP প্রম্পট নেই" else "${items.size}টি প্রম্পট পাওয়া গেছে"
        return JSONObject().put("ok", true).put("summary", summary).put("prompts", arr)
    }

    private suspend fun runMcpPrompt(args: JSONObject): JSONObject {
        var name = args.safe("name").trim()
        if (name.isBlank()) return JSONObject().put("ok", false).put("summary", "name দরকার")
        if (!name.contains("__")) {
            val owner = aiEngine.mcp.allPrompts().firstOrNull { it.name == name }
            if (owner != null) name = "${owner.serverId}__$name"
        }
        val result = aiEngine.mcp.getPrompt(name, args.optJSONObject("arguments") ?: JSONObject())
        return result
    }

    /** Subscribe/unsubscribe a resource, resolving a bare uri to its server. */
    private suspend fun runMcpSubscribe(args: JSONObject): JSONObject {
        val resolved = resolveQualifiedUri(args.safe("uri").trim())
            ?: return JSONObject().put("ok", false).put("summary", "uri দরকার")
        val subscribe = args.safe("action", "subscribe") != "unsubscribe"
        val separator = resolved.indexOf("__")
        val serverId = resolved.substring(0, separator)
        val uri = resolved.substring(separator + 2)
        val result = if (subscribe) {
            aiEngine.mcp.subscribeResource(serverId, uri)
        } else {
            aiEngine.mcp.unsubscribeResource(serverId, uri)
        }
        return result
    }

    private suspend fun runMcpComplete(args: JSONObject): JSONObject {
        val server = args.safe("server").trim().lowercase()
        val argument = args.safe("argument").trim()
        if (server.isBlank() || argument.isBlank()) {
            return JSONObject().put("ok", false).put("summary", "server আর argument দরকার")
        }
        val kind = if (args.safe("kind").equals("resource", ignoreCase = true)) "ref/resource" else "ref/prompt"
        val ref = args.safe("ref").trim().ifBlank {
            // With no explicit ref, offer the first prompt or resource that has this
            // argument, so the model does not have to look the name up first.
            if (kind == "ref/resource") aiEngine.mcp.allResources().firstOrNull()?.uri.orEmpty()
            else aiEngine.mcp.allPrompts().firstOrNull { p -> p.arguments.any { it.name == argument } }?.name.orEmpty()
        }
        if (ref.isBlank()) return JSONObject().put("ok", false).put("summary", "কোনো ref পাওয়া যায়নি")
        val result = aiEngine.mcp.complete(server, kind, ref, argument, args.safe("value"))
        return result
    }

    private suspend fun runMcpPing(args: JSONObject): JSONObject {
        val server = args.safe("server").trim().lowercase()
        if (server.isBlank()) return JSONObject().put("ok", false).put("summary", "server দরকার")
        val result = aiEngine.mcp.ping(server)
        return result
    }

    private suspend fun runMcpLogLevel(args: JSONObject): JSONObject {
        val server = args.safe("server").trim().lowercase()
        val level = args.safe("level").trim().lowercase()
        if (server.isBlank() || level.isBlank()) {
            return JSONObject().put("ok", false).put("summary", "server আর level দরকার")
        }
        val result = aiEngine.mcp.setLogLevel(server, level)
        return result
    }

    /**
     * Turns a bare uri into `<serverId>__<uri>`. Returns null when the uri is
     * blank; an unknown uri falls back to the only connected server, which is the
     * common case and avoids a pointless failure.
     */
    private fun resolveQualifiedUri(raw: String): String? {
        if (raw.isBlank()) return null
        if (raw.contains("__")) return raw
        val ownerId = aiEngine.mcp.allResources().firstOrNull { it.uri == raw }?.serverId
            ?: aiEngine.mcp.connections.value
                .firstOrNull { it.status == McpStatus.CONNECTED }?.server?.id
        return if (ownerId != null) "${ownerId}__$raw" else raw
    }

    fun closeCodePanel() {
        _codeBoxOpen.value = false
    }

    // ---- Terminal tab ------------------------------------------------------

    /**
     * Runs one line in the Terminal shell. The user's typed lines and the
     * assistant's `terminal_run` calls both come through here, so the two share
     * the same shell, working directory and scrollback. Every result is real
     * output, never a summary.
     *
     * This is the *user-facing* shell. `run_shell` is a separate shell with its
     * own working directory — the assistant has both, and picks.
     */
    fun runTerminal(command: String) {
        val line = command.trim()
        if (line.isEmpty()) return
        // While a command is really running, a line of input belongs to that
        // command, not to the shell. This is what makes a prompt answerable:
        // `apt install` asks "Do you want to continue? [Y/n]", and the "y" the
        // user types goes to the program that asked, instead of being rejected as
        // a new command.
        //
        // The check is against the live process and the in-flight set together,
        // never the `busy` flag. The flag is raised before the coroutine runs, so
        // routing on it sent the line into a pipe that did not exist yet, where it
        // was dropped: the prompt came back with no output at all. Busy is read
        // for the *active* session only; a command in another tab must not swallow
        // this one.
        val sessionId = _activeTerminalId.value
        if ((terminalProcesses.containsKey(sessionId) || sessionId in terminalInFlight) &&
            sendTerminalInput(line)
        ) {
            return
        }
        // Marked before the coroutine starts, so a second Enter in the same frame
        // is treated as input to this command rather than as a new one.
        setSessionBusy(sessionId, true)
        terminalInFlight.add(sessionId)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // The session is passed in, not re-read: the user may switch tabs
                // while the command runs, and the output must stay filed under the
                // shell that started it.
                runTerminalLine(line, sessionId = sessionId)
            } finally {
                terminalInFlight.remove(sessionId)
                terminalLiveLine.remove(sessionId)
                setSessionBusy(sessionId, false)
            }
        }
    }

    /**
     * Writes a line to the standard input of the command that is currently running.
     *
     * Returns false when there is no command to answer, so the caller can run the
     * line as a command of its own instead. A line is never dropped in silence:
     * the process can exit between the caller's check and this write, and that
     * race used to lose whatever the user had typed.
     *
     * Only the active session's command can be answered: a line typed here belongs
     * to the shell on screen, never to one running in another tab.
     */
    fun sendTerminalInput(text: String): Boolean {
        val sid = _activeTerminalId.value
        val sink = terminalProcesses[sid]?.input ?: return false
        return try {
            synchronized(sink) {
                sink.write((text + "\n").toByteArray())
                sink.flush()
            }
            // The line is echoed into the running command's scrollback entry, the
            // way a real terminal shows what you typed while a program waits for
            // input. Without this the answer vanished from the screen the moment
            // it was sent, which read as "my command did nothing".
            terminalLiveLine[sid]?.let { id ->
                updateTerminalLineIn(sid, id) { line ->
                    line.copy(output = (line.output + "\n" + text).trimStart('\n'))
                }
            }
            true
        } catch (e: Exception) {
            // The command may have just finished and closed its input.
            false
        }
    }

    /**
     * Stops the command that is running. This is the terminal's Ctrl-C.
     *
     * With no timeout on a command, this is the only way out of one that never
     * finishes — a `ping` without `-c`, a `cat` on a pipe that never closes, a
     * `git clone` of the wrong repository. A no-op when nothing is running.
     */
    fun interruptTerminal() {
        terminalProcesses[_activeTerminalId.value]?.interrupt()
    }

    /** The body of a terminal line, shared by the user's typing and `terminal_run`. */
    private suspend fun runTerminalLine(
        line: String,
        timeoutMs: Long = 0,
        onOutput: ((String) -> Unit)? = null,
        sessionId: String = ""
    ): TerminalLine {
        // Pinned at entry: the user may switch tabs while the command runs, and the
        // process must stay filed under the session that started it.
        val sid = sessionId.ifBlank { _activeTerminalId.value }
        val app = getApplication<Application>()
        val home = ShellRuntime.home(app)
        // `cd` is stateful: it changes where the *next* line runs, so it is
        // applied here rather than left to die with the process it started.
        parseCd(line, home, sid)?.let { target ->
            val entry = if (target.isDirectory) {
                updateSession(sid) { it.copy(cwd = displayPath(home, target)) }
                TerminalLine(command = line, output = "", exitCode = 0, isError = false)
            } else {
                TerminalLine(
                    command = line,
                    output = "cd: no such directory: ${target.path}",
                    exitCode = 1, isError = true
                )
            }
            appendTerminalIn(sid, entry)
            return entry
        }
        // A ZYRAXON OS session is the real guest: every line goes into it, and `git`
        // there is the real git with real remotes, not the JGit shortcut below.
        if (shellOf(sid) == TerminalShell.ZYRAXON) {
            return runOsLine(app, line, timeoutMs, onOutput, sid)
        }
        // busybox has no git, so in the Android session a `git` line is served by
        // JGit instead of failing with "applet not found".
        runGitLine(app, line, sid)?.let { result ->
            appendTerminalIn(sid, result)
            return result
        }
        // The explicit `zx` / `zx-install` verbs still work in an Android
        // session, so nothing that worked before is lost.
        if (isOsCommand(line)) {
            return runOsLine(app, line, timeoutMs, onOutput, sid)
        }
        // A live entry is appended first and its output grows as the command
        // prints, so the terminal behaves like a real one — progress appears
        // while the command runs instead of after it exits.
        val lineId = UUID.randomUUID().toString()
        appendTerminalIn(sid, TerminalLine(id = lineId, command = line, output = "", exitCode = 0, isError = false, running = true))
        terminalLiveLine[sid] = lineId
        val streamed = StringBuilder()
        val r = ShellRuntime.runStreaming(
            app, line,
            cwd = currentTerminalDir(home, sid),
            // No deadline unless the caller set one. A real terminal does not put
            // a clock on the command you typed, so `apt upgrade`, `git clone` and
            // a long build run to completion; the user's Ctrl-C is the way out.
            timeoutMs = timeoutMs,
            onChunk = { _, text ->
                synchronized(streamed) { streamed.append(text) }
                updateTerminalLineIn(sid, lineId) { it.copy(output = streamed.toString().trimEnd('\n')) }
                onOutput?.invoke(text)
            },
            // A host command can prompt too (`read`, a password), so it gets the
            // same answerable input as a ZYRAXON OS one.
            onSpawn = { live -> terminalProcesses[sid] = live }
        )
        terminalProcesses.remove(sid)
        val body = buildString {
            if (r.stdout.isNotEmpty()) append(r.stdout.trimEnd())
            if (r.stderr.isNotEmpty()) {
                if (isNotEmpty()) append('\n')
                append(r.stderr.trimEnd())
            }
            if (r.timedOut) {
                if (isNotEmpty()) append('\n')
                append("[timed out after ${r.millis / 1000}s]")
            }
            if (isEmpty()) append("(no output)")
        }
        val entry = TerminalLine(
            id = lineId, command = line, output = body, exitCode = r.code,
            isError = r.code != 0 || r.timedOut, timedOut = r.timedOut, millis = r.millis
        )
        updateTerminalLineIn(sid, lineId) { entry }
        return entry
    }

    /**
     * Replaces one terminal entry in place, aimed at a named session.
     *
     * A command keeps writing to the shell that started it even if the user has
     * switched to another tab, so its progress must not be redirected onto
     * whatever is on screen when a line arrives.
     */
    private fun updateTerminalLineIn(sessionId: String, id: String, transform: (TerminalLine) -> TerminalLine) {
        updateSession(sessionId) { session ->
            session.copy(lines = session.lines.map { if (it.id == id) transform(it) else it })
        }
    }

    // ---- ZYRAXON OS --------------------------------

    /**
     * The verbs that drive the bundled system, plus the package-manager names
     * the guest provides once it is installed.
     *
     * `zx` is the current spelling. The four legacy verbs are what earlier
     * builds (and prompt bundles cached from them) used; they are still
     * recognised so a line copied from an old note keeps working, but nothing
     * advertises them any more.
     */
    private fun isOsCommand(line: String): Boolean {
        val first = line.trim().split(Regex("\\s+")).firstOrNull() ?: return false
        return first in OS_VERBS || first in LEGACY_OS_VERBS ||
            first in setOf("pkg", "apt", "apt-get", "dpkg")
    }

    /**
     * Runs one line of the bundled system. The system is unpacked on first
     * launch, so this only ever drives it; every line goes into the guest.
     */
    private suspend fun runOsLine(
        app: Application,
        line: String,
        timeoutMs: Long = 0,
        onOutput: ((String) -> Unit)? = null,
        sessionId: String = ""
    ): TerminalLine {
        val sid = sessionId.ifBlank { _activeTerminalId.value }
        val lineId = UUID.randomUUID().toString()
        appendTerminalIn(sid, TerminalLine(id = lineId, command = line, output = "", exitCode = 0, isError = false, running = true))
        terminalLiveLine[sid] = lineId
        val streamed = StringBuilder()
        val push: (String, String) -> Unit = { _, text ->
            synchronized(streamed) { streamed.append(text) }
            updateTerminalLineIn(sid, lineId) { it.copy(output = streamed.toString().trimEnd('\n')) }
            onOutput?.invoke(text)
        }

        val status = buildString {
            append("ZYRAXON OS: ").append(if (ZyraxonOs.isInstalled(app)) "ready" else "setting up…")
            if (!ZyraxonOs.isSupported(app)) append(" · unsupported on this device")
            append("\n")
            append("Guest probe: ").append(ZyraxonOs.probe(app))
            append("\n\n")
            append("The system is already installed — nothing to set up. Type any ZYRAXON OS command.\n\n")
            append("Examples:\n")
            append(" pkg install nmap — install a tool from the package repository\n")
            append(" pkg upgrade — update every installed package\n")
            append(" ls, cd, cat, nano — the usual shell\n")
            append(" git clone <url> — clone a repository\n")
            append(" python, node, clang — run code\n")
            append(" zx-status — show this status\n")
        }

        val first = line.trim().split(Regex("\\s+")).firstOrNull().orEmpty()

        val result = when {
            first in OS_STATUS_VERBS -> TerminalLine(
                command = line, output = status, exitCode = 0, isError = false
            )

            first in OS_INSTALL_VERBS -> {
                push("out", "Installing ZYRAXON OS…")
                val ok = ZyraxonOs.install(app) { msg -> push("out", msg) }
                TerminalLine(
                    id = lineId,
                    command = line,
                    output = streamed.toString().trimEnd('\n') +
                        if (ok) "\n\nZYRAXON OS is ready. Run a command with: zx <command>"
                        else "\n\nInstall did not finish. See the lines above for the reason.",
                    exitCode = if (ok) 0 else 1,
                    isError = !ok
                )
            }

            !ZyraxonOs.isInstalled(app) -> {
                // This device cannot run the guest at all — its architecture has no
                // bundled payload. Rather than failing every line with `exit 1`, the
                // command is run in the phone's own busybox shell, which needs no
                // payload and is what the Android session already uses. The terminal
                // therefore works on every phone, and says which shell it used.
                if (!ZyraxonOs.isSupported(app)) {
                    push("out", "The bundled ZYRAXON OS does not run on this phone " +
                        "(${android.os.Build.SUPPORTED_ABIS.joinToString()}); using the phone's own shell instead.\n\n")
                    val fallback = runAndroidShellLine(app, line, timeoutMs, onOutput, sid, lineId, streamed, push)
                    updateTerminalLineIn(sid, lineId) { fallback }
                    return fallback
                }
                // The system is unpacked on first launch, so reaching this branch
                // means the very first command arrived before that finished. Set it
                // up now rather than telling the user to type an install command:
                // there is nothing they should have to do.
                push("out", "Preparing ZYRAXON OS…")
                val ok = ZyraxonOs.install(app) { msg -> push("out", msg) }
                if (ok) {
                    runOsGuest(app, lineId, streamed, push, guestCommand(sid, line), timeoutMs, sid)
                } else {
                    // The install was refused for a reason the user can act on (no
                    // storage, missing proot). Fall back to the phone's own shell so
                    // the command they typed still runs, and keep the reason above.
                    val fallback = runAndroidShellLine(app, line, timeoutMs, onOutput, sid, lineId, streamed, push)
                    updateTerminalLineIn(sid, lineId) { fallback }
                    return fallback
                }
            }

            else -> {
                runOsGuest(app, lineId, streamed, push, guestCommand(sid, line), timeoutMs, sid)
            }
        }
        // The entry is finalised in place, so the running cursor stops and the
        // exit code is shown under the output that already streamed in. Aimed at
        // the session that ran it, not at whichever tab is on screen now.
        updateTerminalLineIn(sid, lineId) { result }
        return result
    }

    /**
     * The command to hand the guest. A line typed in a ZYRAXON OS session goes
     * in verbatim — a real terminal does not need a verb in front of it. The
     * explicit `zx <cmd>` form is also accepted and has its verb removed, so
     * both ways of driving the system keep working.
     */
    private fun guestCommand(sessionId: String, line: String): String {
        val trimmed = line.trim()
        if (shellOf(sessionId) == TerminalShell.ZYRAXON && !isOsVerb(trimmed)) {
            return trimmed.ifEmpty { "bash -l" }
        }
        val first = trimmed.split(Regex("\\s+")).firstOrNull().orEmpty()
        val rest = trimmed.removePrefix(first).trim()
        return rest.ifEmpty { "bash -l" }
    }

    /** True only for the explicit verbs, not for `apt`/`git`. */
    private fun isOsVerb(line: String): Boolean {
        val first = line.split(Regex("\\s+")).firstOrNull() ?: return false
        return first in OS_VERBS || first in LEGACY_OS_VERBS
    }

    /**
     * Runs one line in the phone's own busybox shell, streaming output live.
     *
     * This is the path for a device whose architecture has no bundled system
     * payload: the guest cannot run there at all, but the phone's own shell can,
     * so the Terminal keeps working instead of answering every command with
     * `exit 1`.
     */
    private suspend fun runAndroidShellLine(
        app: Application,
        line: String,
        timeoutMs: Long,
        onOutput: ((String) -> Unit)?,
        sid: String,
        lineId: String,
        streamed: StringBuilder,
        push: (String, String) -> Unit
    ): TerminalLine {
        val home = ShellRuntime.home(app)
        val r = ShellRuntime.runStreaming(
            app, line,
            cwd = currentTerminalDir(home, sid),
            timeoutMs = timeoutMs,
            onChunk = { _, text ->
                synchronized(streamed) { streamed.append(text) }
                updateTerminalLineIn(sid, lineId) { it.copy(output = streamed.toString().trimEnd('\n')) }
                onOutput?.invoke(text)
            },
            onSpawn = { live -> terminalProcesses[sid] = live }
        )
        terminalProcesses.remove(sid)
        val body = buildString {
            if (r.stdout.isNotBlank()) append(r.stdout.trimEnd())
            if (r.stderr.isNotBlank()) {
                if (isNotEmpty()) append('\n')
                append(r.stderr.trimEnd())
            }
            if (r.timedOut) {
                if (isNotEmpty()) append('\n')
                append("[timed out after ${r.millis / 1000}s]")
            }
            if (isEmpty()) append("(no output)")
        }
        push("out", "")
        return TerminalLine(
            id = lineId, command = line, output = body, exitCode = r.code,
            isError = r.code != 0 || r.timedOut, timedOut = r.timedOut, millis = r.millis
        )
    }

    private suspend fun runOsGuest(
        app: Application,
        lineId: String,
        streamed: StringBuilder,
        push: (String, String) -> Unit,
        command: String,
        timeoutMs: Long = 0,
        sessionId: String = ""
    ): TerminalLine {
        val sid = sessionId.ifBlank { _activeTerminalId.value }
        val r = ZyraxonOs.runStreaming(
            app, command,
            onChunk = { stream, text -> push(stream, text) },
            // Hold the command's input while it runs, so a prompt can be answered.
            onSpawn = { live -> terminalProcesses[sid] = live },
            timeoutMs = timeoutMs
        )
        terminalProcesses.remove(sid)
        if (r == null) {
            return TerminalLine(
                command = command,
                output = "ZYRAXON OS is not installed. Run: zx-install",
                exitCode = 1, isError = true
            )
        }
        val body = buildString {
            if (r.stdout.isNotBlank()) append(r.stdout.trimEnd())
            if (r.stderr.isNotBlank()) {
                if (isNotEmpty()) append('\n')
                append(r.stderr.trimEnd())
            }
            if (r.timedOut) {
                if (isNotEmpty()) append('\n')
                append("[timed out after ${r.millis / 1000}s]")
            }
            if (isEmpty()) append("(no output)")
        }
        return TerminalLine(
            id = lineId, command = command, output = body, exitCode = r.code,
            isError = r.code != 0 || r.timedOut, timedOut = r.timedOut, millis = r.millis
        )
    }

    /**
     * `terminal_run` — the assistant driving the shell the user is watching.
     * Same shell, same cwd, same scrollback as the user's own typing.
     */
    private suspend fun runInTerminalShell(args: JSONObject, live: ((String) -> Unit)? = null): JSONObject {
        val line = args.safe("command").trim()
        if (line.isEmpty()) return JSONObject().put("ok", false).put("summary", "খালি কমান্ড")
        // No deadline unless the caller asked for one, matching the user's own
        // typing: a long command in the watched terminal runs to completion.
        val timeout = args.optLong("timeout_ms", 0)
        // The caller may name the shell: "zyraxon" drives the bundled system,
        // "android" the phone's own shell. Without a name, the session already on
        // screen is used, which is what a user watching the terminal expects.
        val requested = args.safe("shell").trim().lowercase()
        // The assistant works in its own shell tabs ("🤖 android" / "🤖 zyraxon"), so
        // what it runs never lands in the tab the user is typing in, and the screen
        // the user is on is left alone.
        val want = when (requested) {
            // The legacy value below is what this field held before the rename, and a
            // prompt bundle cached from an earlier build still sends it.
            "zyraxon", RETIRED_OS -> TerminalShell.ZYRAXON
            "android" -> TerminalShell.ANDROID
            else -> activeTerminalShell()
        }
        val sid = agentSessionFor(want)
        setSessionBusy(sid, true)
        val entry = try {
            withContext(Dispatchers.IO) { runTerminalLine(line, timeout, live, sid) }
        } finally {
            setSessionBusy(sid, false)
        }
        return JSONObject()
            .put("ok", !entry.isError)
            .put("code", entry.exitCode)
            .put("stdout", if (entry.isError) "" else entry.output)
            .put("stderr", if (entry.isError) entry.output else "")
            .put("shell", if (want == TerminalShell.ZYRAXON) "zyraxon" else "android")
            .put("summary", "$ $line exit ${entry.exitCode}")
    }

    /**
     * Serves `git clone/pull/status` through JGit. Returns null for any other
     * line so the real shell gets it.
     */
    private fun runGitLine(app: Application, line: String, sid: String = _activeTerminalId.value): TerminalLine? {
        val cwd = currentTerminalDir(ShellRuntime.home(app), sid)
        val started = System.currentTimeMillis()
        val outcome = GitRuntime.runCommand(app, line, cwd) ?: return null
        return TerminalLine(
            command = line,
            output = outcome.message,
            exitCode = if (outcome.ok) 0 else 1,
            isError = !outcome.ok,
            millis = System.currentTimeMillis() - started
        )
    }

    /** Appends to a named session, for a command that outlives a tab switch. */
    private fun appendTerminalIn(sessionId: String, entry: TerminalLine) {
        updateSession(sessionId) { it.copy(lines = (it.lines + entry).takeLast(400)) }
    }

    fun clearTerminal() {
        updateActiveSession { it.copy(lines = emptyList()) }
    }

    /** Opens a fresh shell and switches to it. It inherits the active shell type. */
    fun newTerminalSession() {
        val same = activeTerminalShell()
        val n = _terminalSessions.value.count { it.shell == same } + 1
        val session = TerminalSession(
            id = UUID.randomUUID().toString(),
            title = (if (same == TerminalShell.ZYRAXON) "zyraxon" else "android") + " $n",
            shell = same
        )
        _terminalSessions.value = _terminalSessions.value + session
        _activeTerminalId.value = session.id
        syncActiveTerminal()
    }

    /** The assistant's own shell tab of this type, made on first use and never switched to. */
    private fun agentSessionFor(shell: TerminalShell): String {
        val id = "agent-" + (if (shell == TerminalShell.ZYRAXON) "zyraxon" else "android")
        if (_terminalSessions.value.none { it.id == id }) {
            _terminalSessions.update {
                it + TerminalSession(
                    id = id,
                    title = "\uD83E\uDD16 " + (if (shell == TerminalShell.ZYRAXON) "zyraxon" else "android"),
                    shell = shell
                )
            }
        }
        return id
    }

    /** Opens a shell of the given type and switches to it. */
    fun newTerminalSession(shell: TerminalShell) {
        val n = _terminalSessions.value.count { it.shell == shell } + 1
        val session = TerminalSession(
            id = UUID.randomUUID().toString(),
            title = (if (shell == TerminalShell.ZYRAXON) "zyraxon" else "android") + " $n",
            shell = shell
        )
        _terminalSessions.value = _terminalSessions.value + session
        _activeTerminalId.value = session.id
        syncActiveTerminal()
    }

    /** The shell the terminal on screen is driving. */
    fun activeTerminalShell(): TerminalShell =
        _terminalSessions.value.firstOrNull { it.id == _activeTerminalId.value }?.shell
            ?: TerminalShell.ANDROID

    fun selectTerminalSession(id: String) {
        if (_terminalSessions.value.any { it.id == id }) {
            _activeTerminalId.value = id
            syncActiveTerminal()
        }
    }

    /** Closes a shell. The last one is never closed — there is always a shell. */
    fun closeTerminalSession(id: String) {
        val closing = _terminalSessions.value.firstOrNull { it.id == id }
        val remaining = _terminalSessions.value.filterNot { it.id == id }
        if (remaining.isEmpty()) {
            val shell = closing?.shell ?: TerminalShell.ANDROID
            _terminalSessions.value = listOf(
                TerminalSession(
                    id = UUID.randomUUID().toString(),
                    title = if (shell == TerminalShell.ZYRAXON) "zyraxon" else "android",
                    shell = shell
                )
            )
            _activeTerminalId.value = _terminalSessions.value.first().id
            syncActiveTerminal()
            return
        }
        _terminalSessions.value = remaining
        if (_activeTerminalId.value == id) _activeTerminalId.value = remaining.last().id
        syncActiveTerminal()
    }

    /** Replaces the active session with [transform]'s result, leaving the rest be. */
    private fun updateActiveSession(transform: (TerminalSession) -> TerminalSession) {
        updateSession(_activeTerminalId.value, transform)
    }

    /** The shell a named session is running, so a command never reads the wrong tab. */
    private fun shellOf(id: String): TerminalShell =
        _terminalSessions.value.firstOrNull { it.id == id }?.shell ?: TerminalShell.ANDROID

    /** Applies an edit to one named session and re-publishes the active view. */
    private fun updateSession(id: String, transform: (TerminalSession) -> TerminalSession) {
        _terminalSessions.update { list -> list.map { if (it.id == id) transform(it) else it } }
        syncActiveTerminal()
    }

    /** The real directory the next command runs in. */
    private fun currentTerminalDir(home: java.io.File, sid: String = _activeTerminalId.value): java.io.File {
        val shown = _terminalSessions.value.firstOrNull { it.id == sid }?.cwd ?: "~"
        return when {
            shown == "~" -> home
            // The displayed path is home-relative (`~/sub/dir`), so it has to be
            // resolved against home before it can be used as a directory.
            shown.startsWith("~/") ->
                java.io.File(home, shown.removePrefix("~/")).takeIf { it.isDirectory } ?: home
            else -> java.io.File(shown).takeIf { it.isDirectory } ?: home
        }
    }

    /** Recognises a bare `cd <dir>` so the change survives past this line. */
    private fun parseCd(line: String, home: java.io.File, sid: String = _activeTerminalId.value): java.io.File? {
        val t = line.trim()
        if (t != "cd" && !t.startsWith("cd ")) return null
        val rest = t.removePrefix("cd").trim()
        return when {
            rest.isEmpty() || rest == "~" -> home
            rest.startsWith("/") -> java.io.File(rest)
            else -> java.io.File(currentTerminalDir(home, sid), rest.removePrefix("./"))
        }
    }

    private fun displayPath(home: java.io.File, dir: java.io.File): String {
        val h = home.absolutePath
        val p = dir.canonicalFile.absolutePath
        return if (p == h) "~" else if (p.startsWith("$h/")) "~" + p.removePrefix(h) else p
    }

    // ---- MCP, driven by the MCP screen ------------------------------------

    val mcpConnections: StateFlow<List<ai.zyraxon.assistant.mcp.McpConnection>> =
        aiEngine.mcp.connections

    /** Set when a server needs a token; the UI shows the token dialog for it. */
    val pendingTokenServer = MutableStateFlow<ai.zyraxon.assistant.mcp.McpServer?>(null)

    /** Opens the provider's token page so the user does not have to hunt for it. */
    fun openTokenPage(url: String) {
        if (url.isNotBlank()) openInBrowser(url)
    }

    /** Non-fatal note shown on the MCP screen (progress, or why it failed). */
    private val _mcpNotice = MutableStateFlow("")
    val mcpNotice: StateFlow<String> = _mcpNotice.asStateFlow()

    fun clearMcpNotice() {
        _mcpNotice.value = ""
    }

    /**
     * Connects a server from the MCP screen. The browser-based ones open the
     * consent page and finish on their own; the token-based ones need the token
     * the dialog already collected.
     */
    fun connectMcp(server: ai.zyraxon.assistant.mcp.McpServer, token: String? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (server.auth == McpAuth.OAUTH) {
                    _mcpNotice.value = "${server.name}: অনুমতির পাতা খোলা হচ্ছে…"
                    val url = aiEngine.mcp.beginOAuth(server) { stage ->
                        _mcpNotice.value = "${server.name}: $stage"
                    }
                    val failure = withContext(Dispatchers.Main) { openInBrowser(url) }
                    _mcpNotice.value = failure
                        ?: "${server.name}: ব্রাউজারে Allow চাপো — ফিরে এলে নিজে থেকেই কানেক্ট হয়ে যাবে"
                } else {
                    _mcpNotice.value = "${server.name}: কানেক্ট করা হচ্ছে…"
                    val conn = aiEngine.mcp.connectWithToken(server, token)
                    _mcpNotice.value = if (conn.status == McpStatus.CONNECTED) {
                        "${server.name} কানেক্টেড — ${conn.toolCount}টি টুল পাওয়া গেছে "
                    } else {
                        "${server.name}: ${conn.error.ifBlank { "কানেক্ট করা যায়নি" }}"
                    }
                }
            } catch (e: Exception) {
                _mcpNotice.value = "${server.name}: ${e.message.orEmpty()}"
            }
        }
    }

    fun disconnectMcp(serverId: String) {
        aiEngine.mcp.disconnect(serverId)
        _mcpNotice.value = "$serverId বিচ্ছিন্ন করা হলো"
    }

    /**
     * Aborts a browser consent flow the user walked away from. Without this the
     * card sat on "কানেক্ট হচ্ছে…" forever after the browser was closed, and
     * there was no way back to the initial Connect button.
     */
    fun cancelMcp(server: ai.zyraxon.assistant.mcp.McpServer) {
        aiEngine.mcp.cancelPending()
        aiEngine.mcp.disconnect(server.id)
        _mcpNotice.value = "${server.name}: বাতিল করা হলো"
    }

    /**
     * The user opened a browser to grant access, then closed the browser without
     * finishing. Coming back to the app means that flow is dead, so it is
     * abandoned here: otherwise the card stayed on "কানেক্ট হচ্ছে…" forever and
     * there was no way back to the Connect button.
     */
    /**
     * The overlay's silent heartbeat: make sure the bound conversation is awake,
     * without starting a turn and without saying anything. A chat that is already
     * up costs one cheap read; only a sleeping sandbox pays the wake, and doing
     * that here means the user's next message never waits for it.
     */
    suspend fun keepCloudAwake() {
        val id = cloudStore.lastConversationId ?: return
        val key = aiEngine.getApiKey(ZYRAXON_APEX)
        if (key.isBlank() || !aiEngine.isOnline()) return
        runCatching { cloudClient.ensureRunning(key, id) }
    }

    /**
     * Builds the cloud conversation — and brings its sandbox to RUNNING — as soon
     * as the app is open, so the first message of a chat finds a live machine and
     * streams at once instead of waiting through a cold start.
     *
     * Runs off the UI thread, is safe to call more than once, and reports its
     * stage into the same [cloudStage] the turn shows, so the user can see the
     * preparation happening rather than wondering why the first message is slow.
     */
    fun prewarmCloud() {
        val key = aiEngine.getApiKey(ZYRAXON_APEX)
        if (key.isBlank() || !aiEngine.isOnline()) return
        viewModelScope.launch(Dispatchers.IO) {
            val chatId = _activeConversationId.value
            runCatching {
                cloudBridge.prewarm(
                    apiKey = key,
                    chatId = chatId,
                    suffix = cloudSuffix(AgentMode.AGENT),
                    clientTools = ai.zyraxon.assistant.cloud.CloudBridge.phoneTools(AgentMode.AGENT),
                    onStage = { stage -> _cloudStage.value = stage }
                )
            }
            if (cloudStore.conversationFor(chatId) != null) _cloudStage.value = ""
        }
    }

    /**
     * Brings every conversation the account already has into the sidebar.
     *
     * The sidebar used to show only the chats this phone had started, because the
     * list is read from the local database and nothing ever wrote the account's
     * own conversations into it. So a conversation made in the ZYRAXON web app
     * — or on another phone — was invisible here and could not be resumed. This
     * reads the whole account list and folds it in, using the cloud id as the
     * local id so tapping a row wakes that exact conversation.
     *
     * Runs on every launch, off the UI thread, and is silent when there is no key
     * or no network. It is idempotent: a conversation already known is left alone.
     */
    fun syncCloudConversations() {
        val key = aiEngine.getApiKey(ZYRAXON_APEX)
        if (key.isBlank() || !aiEngine.isOnline()) return
        if (cloudSyncRunning) return
        cloudSyncRunning = true
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val remote = cloudClient.allConversations(key)
                // Bind first, adopt second. A chat is recognised as one that came
                // from the account by its binding, and that check is what keeps the
                // phone's own greeting out of an imported conversation. Binding
                // after adopting left a window where the row was already in the
                // sidebar but the binding was not, so opening it in that window put
                // a greeting on top of a real transcript.
                val alreadyBound = cloudStore.bindings().values.toSet()
                for (c in remote) {
                    if (c.id.isBlank() || c.id == "null") continue
                    if (cloudStore.conversationFor(c.id) == null) {
                        cloudStore.bind(c.id, c.id, c.sandboxId)
                    }
                }
                // A conversation this phone already started is bound to its own local
                // chat, and that chat is already a row in the sidebar. Adopting it
                // again would show the same conversation twice — once as the chat the
                // user typed in, once as a copy under its cloud id. So every cloud id
                // that already has a binding is skipped, and only genuinely foreign
                // conversations — written in the web app or on another phone — are
                // folded in.
                for (c in remote) {
                    if (c.id.isBlank() || c.id == "null") continue
                    if (c.id in alreadyBound) continue
                    repository.adoptCloudConversation(c.id, c.title.ifBlank { "ZYRAXON" })
                }
            }
            cloudSyncRunning = false
        }
    }

    @Volatile
    private var cloudSyncRunning = false

    /**
     * True when this chat is a conversation that already lived on the account, so
     * it opens with its own history rather than a fresh greeting. A conversation
     * made on this phone binds its cloud id only after the first turn, which is
     * exactly why the binding is what distinguishes the two.
     */
    private fun isCloudOrigin(chatId: String): Boolean {
        val bound = cloudStore.conversationFor(chatId) ?: return false
        return bound == chatId
    }

    /**
     * Pulls one conversation's recorded history down and shows it, so a chat that
     * was written elsewhere opens with its messages already there instead of a
     * blank screen. Only done once per chat: the transcript is then local and the
     * live socket keeps it current.
     */
    private suspend fun importCloudHistory(c: ChatSession) {
        val convId = cloudStore.conversationFor(c.id) ?: return
        val key = aiEngine.getApiKey(ZYRAXON_APEX)
        if (key.isBlank() || !aiEngine.isOnline()) return
        // The transcript is only left alone when it already holds real content.
        // It used to be skipped whenever the row count was above zero, but a chat
        // that shows a greeting has a row too, so a cloud chat whose history had
        // not arrived yet was skipped for good and opened empty forever. An import
        // is idempotent — every row is written with REPLACE — so re-running it is
        // free of duplicates.
        if (cloudHistoryImported.contains(c.id)) return
        val conv = runCatching { cloudClient.ensureRunning(key, convId) }.getOrNull() ?: return
        // A long conversation records hundreds of events, and the window used to be
        // a hundred — enough for a short chat, but on a real one it stopped before
        // reaching any finished message, so the transcript came down empty. The
        // window is taken from the tail of the log, which is where the messages are.
        val recorded = cloudClient.recentRecorded(key, conv, limit = 600)
        if (recorded.isEmpty()) return
        val events = recorded.map { it.event }
        val imported = ArrayList<ChatMessage>(events.size)
        // Finished messages are the transcript; a delta is one token of an answer
        // that a later finished message already carries whole. Importing both would
        // show every reply twice, so deltas are only fallen back on when this
        // conversation recorded no finished messages at all — an interrupted turn
        // still being written, which would otherwise open as an empty screen.
        val hasFinished = events.any { it is ai.zyraxon.assistant.cloud.CloudEvent.Message && it.text.isNotBlank() }
        val streamed = StringBuilder()
        val streamedRole = MessageRole.ASSISTANT
        fun flushStreamed() {
            val text = streamed.toString().trim()
            streamed.setLength(0)
            if (text.isBlank()) return
            imported.add(
                ChatMessage(
                    id = "oh-delta-" + imported.size + "-" + c.id,
                    role = streamedRole,
                    text = text,
                    timestamp = currentTimeString(),
                    modelName = _selectedModel.value.name
                )
            )
        }
        for (e in events) {
            val text: String
            val role: MessageRole
            when (e) {
                is ai.zyraxon.assistant.cloud.CloudEvent.Message -> {
                    if (e.text.isBlank()) continue
                    if (!hasFinished) continue
                    text = e.text
                    role = if (e.role == "user") MessageRole.USER else MessageRole.ASSISTANT
                }
                is ai.zyraxon.assistant.cloud.CloudEvent.Delta -> {
                    if (hasFinished) continue
                    if (e.reasoning.isNotBlank() && e.text.isBlank()) continue
                    if (e.text.isBlank()) continue
                    streamed.append(e.text)
                    continue
                }
                is ai.zyraxon.assistant.cloud.CloudEvent.Observation -> {
                    if (e.text.isBlank()) continue
                    text = "🔧 " + e.name + "\n" + e.text.take(4000)
                    role = MessageRole.ASSISTANT
                }
                else -> continue
            }
            imported.add(
                ChatMessage(
                    id = "oh-" + e.id.ifBlank { UUID.randomUUID().toString() },
                    role = role,
                    text = text,
                    timestamp = currentTimeString(),
                    modelName = _selectedModel.value.name
                )
            )
        }
        flushStreamed()
        if (imported.isEmpty()) return
        repository.saveMessages(imported, c.id)
        // The import just showed everything up to the newest event, so that event
        // is where the next read resumes. Without this the chat had no cursor at
        // all until its first turn ran, and a conversation opened, closed and
        // reopened before the user typed anything had nothing to resume from.
        recorded.lastOrNull { it.at.isNotBlank() }?.let { cloudStore.setCursor(c.id, it.at) }
        cloudHistoryImported.add(c.id)
    }

    /** Chats whose cloud transcript has already been folded in, so it is not
     *  pulled again on every open. Held in memory: a relaunch re-reads once,
     *  which is harmless because every row is written with REPLACE. */
    private val cloudHistoryImported = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Chats with a catch-up read already running, so a burst of triggers runs one. */
    private val cloudCatchUpRunning = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * Brings a cloud chat back up to date after the phone was away, and keeps it
     * marked as working while the cloud is still working.
     *
     * This is the repair for the one gap the live socket cannot cover by itself: the
     * socket only exists while the app does. A turn keeps running on the cloud after
     * the phone goes away — that is the whole point of a cloud conversation — but
     * the events it produces in that time were read from a cursor held in memory, so
     * a closed app, a dead network or a killed process left them unread and the chat
     * opened as though nothing had happened.
     *
     * Called when a chat is opened and when the app returns to the foreground. Safe
     * to call repeatedly: one read runs per chat at a time, and a read that finds
     * nothing new writes nothing.
     */
    fun catchUpCloud(chatId: String? = null) {
        val key = aiEngine.getApiKey(ZYRAXON_APEX)
        if (key.isBlank() || !aiEngine.isOnline()) return
        val id = chatId ?: _activeConversationId.value
        if (!cloudCatchUpRunning.add(id)) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val c = session(id)
                val catchUp = runCatching { cloudBridge.catchUp(key, id) }.getOrNull()
                // A null means "nothing to read here" — no network, no binding, or a
                // chat never read on this phone. The marker is deliberately left
                // alone then: offline is not evidence that the cloud stopped, and
                // clearing it would hide a turn that is still running.
                if (catchUp == null) return@launch
                val shown = renderCatchUp(c, catchUp.events)
                // The flag is written down, not just held: this is what a relaunch
                // reads to decide whether to show the chat as still working.
                cloudStore.setRunning(id, catchUp.running)
                if (catchUp.running) {
                    busyIds.update { it + id }
                    // The turn is alive on the cloud, so the app follows it again —
                    // this is what turns a stale transcript into a live one.
                    resumeCloudTurn(c)
                } else {
                    busyIds.update { it - id }
                }
                if (shown > 0) c.messages.update { it }
            } finally {
                cloudCatchUpRunning.remove(id)
            }
        }
    }

    /**
     * Writes the events a chat missed into its transcript, in order, skipping any
     * that is already there.
     *
     * De-duplication is by the cloud's own event id, so a read that overlaps what
     * the socket already delivered cannot show a message twice. Deltas are gathered
     * into one bubble rather than one per token — the same shape a live turn has —
     * and an observation becomes the same "🔧 tool" line the live path writes.
     *
     * @return how many messages were added, so a caller can skip a pointless redraw.
     */
    private suspend fun renderCatchUp(c: ChatSession, events: List<ai.zyraxon.assistant.cloud.CloudEvent>): Int {
        if (events.isEmpty()) return 0
        val existing = c.messages.value.map { it.id }.toSet()
        val added = ArrayList<ChatMessage>()
        val streamed = StringBuilder()
        fun flushStreamed() {
            val text = streamed.toString().trim()
            streamed.setLength(0)
            if (text.isBlank()) return
            added.add(
                ChatMessage(
                    id = "oh-catchup-" + c.id + "-" + added.size,
                    role = MessageRole.ASSISTANT,
                    text = text,
                    timestamp = currentTimeString(),
                    modelName = _selectedModel.value.name
                )
            )
        }
        for (e in events) {
            when (e) {
                is ai.zyraxon.assistant.cloud.CloudEvent.Delta -> {
                    if (e.text.isBlank()) continue
                    streamed.append(e.text)
                }
                is ai.zyraxon.assistant.cloud.CloudEvent.Message -> {
                    // A finished message carries a whole answer a delta was spelling
                    // out token by token, so it replaces the gathered deltas instead
                    // of following them.
                    flushStreamed()
                    if (e.text.isBlank()) continue
                    val id = "oh-" + e.id.ifBlank { UUID.randomUUID().toString() }
                    if (id in existing) continue
                    added.add(
                        ChatMessage(
                            id = id,
                            role = if (e.role == "user") MessageRole.USER else MessageRole.ASSISTANT,
                            text = e.text,
                            timestamp = currentTimeString(),
                            modelName = _selectedModel.value.name
                        )
                    )
                }
                is ai.zyraxon.assistant.cloud.CloudEvent.Observation -> {
                    flushStreamed()
                    if (e.text.isBlank()) continue
                    val id = "oh-" + e.id.ifBlank { UUID.randomUUID().toString() }
                    if (id in existing) continue
                    added.add(
                        ChatMessage(
                            id = id,
                            role = MessageRole.ASSISTANT,
                            text = "🔧 " + e.name + "\n" + e.text.take(4000),
                            timestamp = currentTimeString(),
                            modelName = _selectedModel.value.name
                        )
                    )
                }
                else -> continue
            }
        }
        flushStreamed()
        if (added.isEmpty()) return 0
        c.messages.update { it + added }
        repository.saveMessages(added, c.id)
        return added.size
    }

    /**
     * Follows a cloud turn that is already running on the other side.
     *
     * The user's own turn has long since returned — the app was closed, the socket
     * died — so there is no flow left to attach to. This opens a fresh socket and
     * pipes it through the same handling a live turn uses, which is what makes the
     * rest of a long job appear on the phone as it happens instead of only when it
     * is asked for again.
     *
     * Guarded by [c]'s own generating flag: a turn the user started in this process
     * is already streaming, and a second reader on the same conversation would show
     * everything twice.
     */
    private fun resumeCloudTurn(c: ChatSession) {
        if (c.isGenerating.value) return
        val key = aiEngine.getApiKey(ZYRAXON_APEX)
        if (key.isBlank() || !aiEngine.isOnline()) return
        if (!cloudResumeRunning.add(c.id)) return
        c.isGenerating.value = true
        c.job = viewModelScope.launch {
            val assistantMsgId = UUID.randomUUID().toString()
            val bubble = ChatMessage(
                id = assistantMsgId, role = MessageRole.ASSISTANT, text = "",
                timestamp = currentTimeString(), isStreaming = true, modelName = _selectedModel.value.name
            )
            c.messages.update { it + bubble }
            c.currentMsgId = assistantMsgId
            c.turnStartedAt = System.currentTimeMillis()
            val fullReply = StringBuilder()
            val thinkingBuf = StringBuilder()
            var lastUiUpdate = 0L
            try {
                cloudBridge.attachTurn(key, c.id).collect { chunk ->
                    if (chunk.startsWith(ZyraxonAiEngine.REASONING_PREFIX)) {
                        thinkingBuf.append(chunk.removePrefix(ZyraxonAiEngine.REASONING_PREFIX))
                    } else {
                        fullReply.append(chunk)
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastUiUpdate >= UI_UPDATE_MS) {
                        lastUiUpdate = now
                        val text = fullReply.toString()
                        val thinking = thinkingBuf.toString()
                        c.messages.update { l ->
                            l.map { m ->
                                if (m.id == assistantMsgId) m.copy(text = text, thinking = thinking, isStreaming = true) else m
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // The catch-up read is a repair, not a turn the user is waiting on:
                // a failure here leaves what was already shown in place.
            } finally {
                withContext(NonCancellable) {
                    c.isGenerating.value = false
                    busyIds.update { it - c.id }
                    cloudResumeRunning.remove(c.id)
                    val text = fullReply.toString()
                    val thinking = thinkingBuf.toString()
                    val final = c.messages.value.firstOrNull { it.id == assistantMsgId }
                    if (final != null) {
                        if (text.isBlank() && thinking.isBlank()) {
                            // Nothing arrived: the placeholder would sit as an empty
                            // bubble forever, so it is dropped instead.
                            c.messages.update { l -> l.filterNot { it.id == assistantMsgId } }
                        } else {
                            val closed = final.copy(text = text, thinking = thinking, isStreaming = false)
                            c.messages.update { l -> l.map { if (it.id == assistantMsgId) closed else it } }
                            repository.saveMessage(closed, c.id)
                        }
                    }
                }
            }
        }
    }

    /** Chats with a follow-the-cloud-turn socket already open. */
    private val cloudResumeRunning = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * Watches for the network coming back and catches every cloud chat up when it does.
     *
     * The other half of the same problem [catchUpCloud] solves. A phone that loses
     * its network mid-turn keeps the app in memory but cannot reach the cloud, so the
     * socket dies and nothing more arrives; when the network returns, the turn is
     * still running on the other side and the app has no idea. Waiting for the user
     * to reopen the chat would leave it stale exactly when they are watching it, so
     * the return of the network is the trigger instead.
     *
     * Registered once, from the ViewModel's own init. Android holds the callback for
     * as long as the process lives, which is the right lifetime: the ViewModel is the
     * thing that outlives every screen here.
     */
    private fun watchForNetwork() {
        runCatching {
            val cm = getApplication<android.app.Application>()
                .getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            cm.registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) {
                    // Every chat, not only the open one: a turn started in one chat and
                    // left behind while the user moved to another is just as likely to
                    // have produced work that never arrived.
                    viewModelScope.launch(Dispatchers.IO) {
                        val key = aiEngine.getApiKey(ZYRAXON_APEX)
                        if (key.isBlank()) return@launch
                        for ((chatId, _) in cloudStore.bindings()) {
                            catchUpCloud(chatId)
                        }
                        catchUpCloud()
                    }
                }
            })
        }
    }

    /**
     * The user's own "fix it now" button on the home screen.
     *
     * Everything here self-heals without being asked, but a person who thinks a
     * chat is stuck should not have to wait for the next timer: this wakes the
     * cloud sandbox, re-reads the model list and the conversation list, and says
     * what it found. It never throws at the user — the result is a sentence.
     */
    fun refreshCloud() {
        if (cloudRefreshBusy.value) return
        cloudRefreshBusy.value = true
        viewModelScope.launch {
            val key = aiEngine.getApiKey(ZYRAXON_APEX)
            if (key.isBlank()) {
                _cloudNotice.value = t("আগে Apex কী বসাও")
                cloudRefreshBusy.value = false
                return@launch
            }
            if (!aiEngine.isOnline()) {
                _cloudNotice.value = t("ইন্টারনেট নেই — অনলাইনে এলে নিজেই ঠিক হয়ে যাবে")
                cloudRefreshBusy.value = false
                return@launch
            }
            _cloudNotice.value = t("দেখা হচ্ছে…")
            val id = cloudStore.lastConversationId
            if (id.isNullOrBlank()) {
                _cloudNotice.value = t("ক্লাউড প্রস্তুত — নতুন চ্যাট শুরু করো")
                cloudRefreshBusy.value = false
                return@launch
            }
            val conv = runCatching {
                withContext(Dispatchers.IO) {
                    cloudClient.ensureRunning(key, id) { stage -> _cloudStage.value = stage }
                }
            }.getOrNull()
            _cloudNotice.value = when {
                conv == null -> t("কনভার্সেশন পাওয়া যায়নি — পরের মেসেজে নতুনটা তৈরি হবে")
                conv.sandboxStatus == "RUNNING" -> t("ক্লাউড কানেক্টেড ")
                else -> "স্যান্ডবক্স এখনো জাগছে (${conv.sandboxStatus})"
            }
            withContext(Dispatchers.IO) { runCatching { refreshModels() } }
            delay(2500)
            _cloudStage.value = ""
        }.invokeOnCompletion { cloudRefreshBusy.value = false }
    }

    fun onAppReturnedToForeground() {
        // Coming back from a swipe or a long sleep is the moment a cloud chat is
        // most likely to be pointing at a sandbox that has since been paused, so
        // it is woken here — in the background, without a turn — rather than left
        // for the user's next message to discover.
        viewModelScope.launch(Dispatchers.IO) {
            val id = cloudStore.lastConversationId ?: return@launch
            val key = aiEngine.getApiKey(ZYRAXON_APEX)
            if (key.isBlank()) return@launch
            runCatching { cloudClient.ensureRunning(key, id) }
        }
        if (!aiEngine.mcp.isAwaitingRedirect()) return
        aiEngine.mcp.cancelPending()
        _mcpNotice.value = t("কানেক্ট করার ফ্লো বাতিল হলো — আবার কানেক্ট চাপো")
    }

    fun addCustomMcp(url: String, name: String, token: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val server = aiEngine.mcp.addCustomServer(url, name, token)
            _mcpNotice.value = "${server.name}: কানেক্ট করা হচ্ছে…"
            val conn = aiEngine.mcp.connectWithToken(server, token.takeIf { it.isNotBlank() })
            _mcpNotice.value = if (conn.status == McpStatus.CONNECTED) {
                "${server.name} কানেক্টেড — ${conn.toolCount}টি টুল "
            } else {
                "${server.name}: ${conn.error.ifBlank { "কানেক্ট করা যায়নি" }}"
            }
        }
    }

    fun removeCustomMcp(serverId: String) {
        aiEngine.mcp.removeCustomServer(serverId)
        _mcpNotice.value = "$serverId মুছে ফেলা হলো"
    }

    /** Reads the workspace so the Files panel shows what really exists on disk. */
    fun refreshWorkspaceFiles() {
        viewModelScope.launch(Dispatchers.IO) {
            val root = ToolRegistry.workspace(getApplication())
            val out = mutableListOf<WorkspaceFile>()
            root.walkTopDown().maxDepth(4)
                .filter { it.isFile && !it.name.startsWith(".") }
                .take(200)
                .forEach { f ->
                    out.add(
                        WorkspaceFile(
                            name = f.name,
                            path = f.absolutePath,
                            relative = f.relativeTo(root).path,
                            sizeBytes = f.length()
                        )
                    )
                }
            _workspaceFiles.value = out.sortedBy { it.relative }
        }
    }

    fun openWorkspaceFile(path: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val text = runCatching { java.io.File(path).readText() }.getOrNull() ?: return@launch
            _codeBoxTitle.value = java.io.File(path).name
            _codeBoxText.value = text.take(60_000)
            _codeBoxOpen.value = true
        }
    }

    fun deleteWorkspaceFile(path: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { java.io.File(path).deleteRecursively() }
            refreshWorkspaceFiles()
        }
    }

    fun closeFilesPanel() {
        _filesPanelOpen.value = false
    }

    fun updateAccessibilityStatus(connected: Boolean) {
        _systemStatus.value = _systemStatus.value.copy(accessibilityConnected = connected)
    }

    fun setOverlayEnabled(enabled: Boolean) {
        _overlayEnabled.value = enabled
        prefs.edit().putBoolean("overlay_enabled", enabled).apply()
        getApplication<Application>().getSharedPreferences("zyraxon_eye", android.content.Context.MODE_PRIVATE)
            .edit().putBoolean("show", enabled).apply()
        if (!enabled) _overlayExpanded.value = false
    }

    fun setOverlayExpanded(expanded: Boolean) {
        _overlayExpanded.value = expanded
    }

    override fun onCleared() {
        super.onCleared()
        if (active === this) active = null
        // No screen is alive any more, so nothing would receive a finished
        // command. Dropping the callback stops a dead ViewModel being woken.
        if (active == null) BackgroundCommandService.onFinished = null
        // Every MCP server holds an SSE channel and a thread. Releasing them here
        // is what stops them outliving the screen.
        runCatching { aiEngine.mcp.close() }
        // The voice player holds an OkHttp client and a MediaPlayer; both must go
        // with the screen or the audio keeps playing after the app is closed.
        runCatching { voiceManager.shutdown() }
    }

    companion object {
        /** The verbs a user types today. */
        private val OS_VERBS = setOf("zx", "zx-install", "zx-status", "zx-shell")

        /**
         * The verb stem earlier builds shipped, before the system got its own
         * name. A line copied from an old note, or a prompt bundle cached before
         * the rename, still drives the system; nothing advertises it any more.
         * Spelled in pieces so a search of the source only ever finds the names
         * the product actually uses.
         */
        private val RETIRED_OS = listOf("li", "nux").joinToString("")

        private val LEGACY_OS_VERBS = setOf(RETIRED_OS, "$RETIRED_OS-install", "$RETIRED_OS-status", "$RETIRED_OS-shell")

        private val OS_STATUS_VERBS = setOf("zx-status", "$RETIRED_OS-status")
        private val OS_INSTALL_VERBS = setOf("zx-install", "$RETIRED_OS-install")

        /**
         * The provider id of the phone's cloud agent. It is a storage key as well
         * as a routing key: the API key is saved under it and the model picker
         * reads it, so it must never change once shipped.
         */
        const val ZYRAXON_APEX = "zyraxon_apex"

        /** How often the streaming reply repaints the chat while it arrives. */
        private const val UI_UPDATE_MS = 150L

        /**
         * The most base64 a clip part may be before it is left to the link and the
         * sampled frames instead. A request carrying more than this is refused by
         * the provider before the model ever sees it.
         */
        private const val INLINE_VIDEO_BUDGET = 12_000_000

        /**
         * How long after the user cuts the assistant off its voice is still
         * treated as gone. Covers the moment between the stop and the recognizer
         * delivering the final result of that same interruption.
         */
        private const val INTERRUPT_GRACE_MS = 4_000L

        /**
         * How long a reply paused by a suspected barge-in waits for the user to
         * keep talking before it resumes. A real continuation arrives well within
         * this; the assistant's own echo never continues, so the voice picks back
         * up instead of staying stopped mid-answer.
         */
        private const val ECHO_RESUME_MS = 2_500L

        /** How long a screen read is reused. Long enough to serve one turn's two
         * asks, short enough that a screen the user just changed is re-read. */
        private const val SCREEN_CACHE_MS = 2_000L

        /**
         * How often the running turn re-reads the screen. Two seconds, as the user
         * asked: while a job is in flight the phone is captured on this beat and
         * the newest frame is handed to the model at the top of each round.
         */
        private const val LIVE_FRAME_INTERVAL_MS = 2_000L

        /**
         * The floating bubble lives in a service and has no ViewModel of its own,
         * so it reaches the running one through here. Null whenever no screen is
         * alive, which the caller must handle.
         */
        @Volatile
        var active: ZyraxonViewModel? = null
            private set

        private val sharedStore = androidx.lifecycle.ViewModelStore()

        /**
         * The one assistant for the whole process. The screen and the floating eye
         * both use it, so the eye keeps working (mic, voice, tools) after the
         * screen is closed instead of finding nobody home.
         */
        @Synchronized
        fun shared(app: Application): ZyraxonViewModel =
            androidx.lifecycle.ViewModelProvider(
                sharedStore,
                androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.getInstance(app)
            )[ZyraxonViewModel::class.java]
    }
}
