package com.abrah.nightmare.agent

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.abrah.nightmare.ImageCaption
import com.abrah.nightmare.ImageStore
import com.abrah.nightmare.ImageTagger
import com.abrah.nightmare.api.ApiCore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * ⭐⭐ The agent's chat as its view sees it — the items, whether it is working, the chosen start
 * ([mode]), the attached picture, the setups — held by the view model so a conversation
 * survives switching views (`ui/AgentScreen.kt`).
 * ⚠ Compose state is written on the main thread only: the loop runs on IO and posts back.
 */
class AgentSession(
    private val ctx: Context,
    private val core: ApiCore,
    private val host: CanvasHost,
    private val scope: CoroutineScope,
    clock: () -> Long = android.os.SystemClock::elapsedRealtime,
) {
    private val store = ChatStore(ctx)
    /** ⭐ The chat as the app was closed on it ([ChatStore]). */
    private val kept: ChatStore.Kept? = store.read()
    val items = mutableStateListOf<ChatItem>().apply { addAll(kept?.items.orEmpty()) }
    var busy by mutableStateOf(false)
        private set
    var config by mutableStateOf(AgentConfig.load(ctx))
        private set
    var profiles by mutableStateOf(AgentConfig.profiles(ctx))
        private set
    /** ⭐ The chat's start (Create · Create & Run · Edit current); null = just talk. */
    var mode by mutableStateOf<AgentMode?>(kept?.mode)
    /** ⭐ The picture waiting to go with the next message — a copy on disk. */
    var attached by mutableStateOf<String?>(kept?.attached)
        private set
    /** ⭐ The words in the message box, not sent yet. ⚠ Here and not in the box: a look at the flow or at the setup takes the box away. */
    var draft by mutableStateOf(kept?.draft.orEmpty())

    /** ⭐ Each provider's model ids, fetched once per address and key ([loadedFor]) for the search box. */
    val models = mutableStateMapOf<Provider, List<String>>()
    /** ⚠ What each of [models] was fetched for ([listFor]): another address or key fetches again. */
    private val loadedFor = HashMap<Provider, String>()
    /** ⚠ The fetch running now, provider and [listFor] tag: only the newest request's list is kept. */
    private var loading: Pair<Provider, String>? = null
    var modelsLoading by mutableStateOf(false)
        private set
    var modelsError by mutableStateOf<String?>(null)
        private set

    /** ⭐ The chat model at work now, by name, for the line over the Chat's bar (Abraham, 2027-01-01: "each model running"); null while a tool is. */
    var atWork by mutableStateOf<String?>(null)
        private set

    private fun namedAtWork(m: ChatModel): ChatModel = object : ChatModel by m {
        override fun complete(messages: org.json.JSONArray, tools: org.json.JSONArray): org.json.JSONObject {
            val name = config.let { ChatLog.modelOf(it.provider, it.model, com.abrah.nightmare.vlm.PhoneChat.label) }
            scope.launch(Dispatchers.Main) { atWork = name }
            try { return m.complete(messages, tools) } finally { scope.launch(Dispatchers.Main) { atWork = null } }
        }
    }

    @Volatile private var agent: Agent? = null
    /** [agent] was told of the web search. */
    private var searches = false
    /** What was said to the model before the app was closed, until an [Agent] has it. */
    @Volatile private var before: org.json.JSONArray? = kept?.history
    /** The person's newest message, their own words only: a picture's description has numbers too. */
    @Volatile private var said = ""
    /** The chat's answer it is about ([answerBefore]). */
    @Volatile internal var offered: String? = null
    /** The client of the chat's newest [Agent], for [stop]. */
    @Volatile private var llm: ChatModel? = null
    private var job: Job? = null
    private val meter = ChatMeter(clock)
    @Volatile private var stopping = false
    private val asks = ConcurrentHashMap<Int, CompletableFuture<Int>>()
    private val nextAsk = AtomicInteger(kept?.items.orEmpty().maxOfOrNull { (it as? ChatItem.Ask)?.id ?: 0 } ?: 0)
    /** `attachment:N` → its file, for the agent's `input_images`. */
    private val attachments = ConcurrentHashMap<String, String>(kept?.attachments.orEmpty())

    /**
     * ⭐ At the start every file the kept chat does not name (a dropped attachment, a picture taken out of it) is nobody's:
     * `filesDir/agent` grew without bound.
     * ⚠ Joined before anything writes there, or a picture attached at once could be swept.
     */
    @Volatile private var cleanup: Job = scope.launch(Dispatchers.IO) { store.sweep(kept) }

    private val states = java.util.concurrent.atomic.AtomicLong()

    /** ⭐ The chat as it is now, to disk. [now]: before this returns, as the app goes out of sight. Main thread. */
    fun keep(now: Boolean = false) {
        val n = states.incrementAndGet()
        val lines = items.toList()
        lines.forEach { if (it is ChatItem.Picture && it.image != null) host.keepFlowOf(it) }
        // ⚠ In this order: [send] sets the one before it drops the other, on its own thread.
        val past = before
        val a = agent
        val named = attachments.toMap()
        val m = mode
        val typed = draft
        val picture = attached
        val write = {
            runCatching { store.put(n) { ChatStore.Kept(lines, a?.sofar() ?: past ?: org.json.JSONArray(), named, m, typed, picture) } }
                .onFailure { android.util.Log.w("Agent", "the chat was not kept: $it") }
        }
        if (now) write() else scope.launch(Dispatchers.IO) { write() }
    }

    /** False = not sent: the box keeps the words. */
    fun send(text: String): Boolean {
        val t = text.trim()
        val picture = attached
        if ((t.isEmpty() && picture == null) || busy) return false
        // ⚠ Said, not swallowed, and the words stay for after the setup.
        if (!config.ready) {
            android.util.Log.i("Agent", "send refused: setup not ready (model=${config.model.isNotBlank()} key=${config.hasKey})")
            items += ChatItem.Error(ctx.getString(com.abrah.nightmare.R.string.agent_not_ready))
            return false
        }
        meter.start()
        val head = logHead()
        // ⭐ The start choice travels with the chat's FIRST message, where the model reads it once.
        val first = items.none { it is ChatItem.User }
        // ⚠ Before their message stands in the list.
        offered = answerBefore(items)
        items += ChatItem.User(t)
        said = t
        picture?.let { items += ChatItem.Picture(it) }
        attached = null
        // ⚠ The box empties itself after this: the words are in the list.
        draft = ""
        keep()
        busy = true
        stopping = false
        job = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val note = picture?.let { meter.tool("describe") { describe(it) } }
                    val sent = listOfNotNull(
                        AgentTools.modeNote(mode).takeIf { first && mode != null },
                        note,
                        t.ifEmpty { null },
                    ).joinToString("\n")
                    val onPhone = config.provider == Provider.PHONE
                    val search = config.searchNow != null
                    // ⭐ Web search switched meanwhile: the model is told anew what it can do, and the conversation goes on.
                    val a = agent?.takeIf { searches == search } ?: Agent(
                        namedAtWork(meter.of(client().also { llm = it })),
                        meter.of(AgentTools(
                            ctx, core, host, ::ask, attachments = { attachments.toMap() }, stopped = { stopping }, said = { said.takeIf { onPhone } }, offered = { offered },
                            search = ChatSearch({ config.searchNow }, { AgentConfig.searchKey(ctx, it) }),
                        )),
                        AgentTools.systemPrompt(ctx, language(), config.instructions, webSearch = search),
                        words = { english, said -> said(english, said).orEmpty() },
                        before = agent?.sofar() ?: before,
                    ).also { agent = it; searches = search; before = null }
                    a.send(sent, emit = { item -> withLog(explained(item), a).takeUnless { it is ChatItem.Assistant && it.text.isBlank() }?.let { scope.launch(Dispatchers.Main) { items += it } } }, cancelled = { stopping })
                }
            } catch (e: Exception) {
                items += withLog(ChatItem.Error(e.message ?: e.javaClass.simpleName), agent, e)
            } finally {
                items += meter.took(head())
                busy = false
                keep()
            }
        }
        return true
    }

    /**
     * ⭐⭐ An error with its log (Abraham, 2026-12-31: "Why error but no log share?"), made as it happens. ⚠⚠ Never in it: the conversation, the key,
     * a server's address ([com.abrah.nightmare.ErrorReport.ofPromptModel]); a provider's refusal may quote them.
     */
    internal fun withLog(item: ChatItem, a: Agent?, e: Throwable? = null): ChatItem {
        if (item !is ChatItem.Error) return item
        val c = config
        val history = a?.history
        // ⚠ The tools hand the canvas's prompts to the model, and the person's own instructions go with every request.
        val flows = runCatching { host.privateTexts() }.getOrElse { com.abrah.nightmare.RunFacts.privateTexts() }
        val words = listOf(said, c.instructions) + flows + ChatLog.searched(history) + (0 until (history?.length() ?: 0)).mapNotNull { i ->
            history?.optJSONObject(i)?.takeIf { it.optString("role") in setOf("user", "assistant") && !it.isNull("content") }?.optString("content")
        }
        val home = runCatching { java.net.URI(c.baseUrl).host }.getOrNull()
        val facts = listOfNotNull(
            "chat model: " + ChatLog.modelOf(c.provider, c.model, com.abrah.nightmare.vlm.PhoneChat.label),
            llm?.facts, meter.soFar(),
        ).joinToString("\n")
        val log = runCatching {
            com.abrah.nightmare.ErrorReport.ofPromptModel(ctx, "the Chat", item.text, facts, e, words, listOfNotNull(AgentConfig.keyFor(ctx, c.provider, c.baseUrl), c.baseUrl, home))
        }.getOrNull()
        return item.copy(log = log)
    }

    /**
     * ⭐ What the log says over its steps. The memory is read as the request starts, so it is what the model finds; the engine's name once it
     * is over: a newer one can have come first ([com.abrah.nightmare.vlm.VlmEngine.update]).
     */
    private fun logHead(): () -> List<String> {
        val free = com.abrah.nightmare.ErrorReport.availableRamBytes()
        val asked = config
        return { logHead(free, asked) }
    }

    private fun logHead(freeBytes: Long, config: AgentConfig): List<String> = ChatLog.head(
        com.abrah.nightmare.BuildConfig.VERSION_NAME,
        runCatching { com.abrah.nightmare.ErrorReport.chipName(com.abrah.nightmare.DeviceProbe.caps()) }.getOrDefault("unknown"),
        freeBytes, com.abrah.nightmare.DeviceProbe.totalRamBytes(),
        config.provider, config.model,
        onPhone = com.abrah.nightmare.vlm.PhoneChat.let { "${it.label} · ${it.source(ctx).model.name}" } + " · " + com.abrah.nightmare.vlm.VlmEngine.named(ctx),
    )

    /**
     * ⭐⭐ An attached picture as the model will hear of it (the user's call, 2026-10-08: the model
     * need not SEE it) — described and tagged ON THE PHONE (Florence-2 PromptGen, WD tagger, when
     * installed), and named `attachment:N` for `set_params` `input_images`. The picture itself
     * never leaves the phone. ⚠ Blocking, IO.
     */
    internal fun describe(path: String): String {
        val id = "attachment:" + (attachments.size + 1)
        attachments[id] = path
        val bmp = ImageStore.forChat(File(path))
        val caption = bmp?.let { runCatching { ImageCaption.caption(ctx, it, ImageCaption.Length.DETAILED) }.getOrNull() }
        val tags = bmp?.let { runCatching { ImageTagger.tags(ctx, it) }.getOrNull() }
        scope.launch(Dispatchers.Main) {
            items += ChatItem.Tool("describe", listOfNotNull(caption?.let { "caption" }, tags?.let { "tags" }).joinToString(" · ").ifEmpty { ctx.getString(com.abrah.nightmare.R.string.agent_no_describe) }, true)
        }
        return buildString {
            append("[The person attached a picture: $id")
            // ⚠ The whole picture's size: [bmp] is a smaller copy.
            ImageStore.sizeOf(File(path))?.let { (w, h) -> append(" (${w}x$h)") }
            append(". ")
            caption?.let { append("Description: $it ") }
            tags?.let { append("Tags: $it ") }
            if (caption == null && tags == null) append("No description models are installed on the phone; ask what it shows if you need to. ")
            append("Place it with set_params input_images, the image node's id as the key and \"$id\" as the value: the photo of img2img / flux_edit, or a Swap flow's control or IP-Adapter picture node.]")
        }
    }

    /** ⭐ A picked picture, copied into the app (a content URI can lose its grant). [ours]: a copy made for this (Send to), which goes once it is read. */
    fun attach(uri: String, ours: Boolean = false) {
        scope.launch {
            cleanup.join()
            val path = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = if (uri.startsWith("content://")) {
                        ctx.contentResolver.openInputStream(android.net.Uri.parse(uri))?.use { it.readBytes() }
                    } else File(uri).readBytes()
                    bytes?.let { b ->
                        File(File(ctx.filesDir, "agent").apply { mkdirs() }, "att_${System.currentTimeMillis()}").apply { writeBytes(b) }.absolutePath
                    }
                }.getOrNull().also { if (ours) File(uri).delete() }
            }
            if (path != null) attached = path else items += ChatItem.Error(ctx.getString(com.abrah.nightmare.R.string.run_picture_unreadable))
        }
    }

    /** ⭐ A picture a Run of the canvas made: its pixels, the clip it is the still of, its Output and its id. */
    class Made(val picture: android.graphics.Bitmap, val clip: String?, val node: String, val image: String)

    /** ⭐ A canvas Run pressed in the Agent view: its pictures join the chat. Main thread. */
    fun showPictures(bitmaps: List<Made>) {
        if (bitmaps.isEmpty()) return
        scope.launch {
            cleanup.join()
            val paths = withContext(Dispatchers.IO) {
                bitmaps.mapIndexed { i, m -> filed(m.picture, "$i") }
            }
            paths.zip(bitmaps).forEach { (path, m) -> items += ChatItem.Picture(path, m.clip, m.node, m.image) }
            keep()
        }
    }

    private fun filed(bmp: android.graphics.Bitmap, name: String): String =
        File(File(ctx.filesDir, "agent").apply { mkdirs() }, "run_${System.currentTimeMillis()}_$name.png")
            .apply { writeBytes(ImageStore.encodePng(bmp)) }.absolutePath

    /** ⭐ Output [node] shows another look ([image]) of a picture that is in the chat as one of [was]: the chat's follows. Main thread. */
    fun follow(node: String, was: Set<String>, image: String, picture: android.graphics.Bitmap) {
        fun mine(it: ChatItem) = it is ChatItem.Picture && it.node == node && it.image in was && it.image != image
        newestLook[node] = image
        if (items.none(::mine)) return
        scope.launch {
            val path = withContext(Dispatchers.IO) { runCatching { filed(picture, "look") }.getOrNull() } ?: return@launch
            // ⚠ Id and file together, or a full disk leaves the old look's file under the new id. ⚠ Another look was chosen while this one was written.
            if (newestLook[node] != image) return@launch
            items.indices.forEach { i -> items[i].let { if (mine(it)) items[i] = (it as ChatItem.Picture).copy(path = path, image = image) } }
            keep()
        }
    }

    /** ⭐ By Output: the look [follow] was last told of. Main thread. */
    private val newestLook = mutableMapOf<String, String>()

    /** ⭐ Out of the chat: the picture was cleared from here. */
    fun remove(image: String) { if (items.removeAll { it is ChatItem.Picture && it.image == image }) keep() }

    fun detach() {
        attached = null
    }

    /**
     * ⭐ A question for the person, BLOCKING the agent's thread until a button is tapped
     * ([answer]) or the chat is stopped ([AgentTools.CANCEL], the last of [options]). Never call it on main.
     * ⚠ [options] are string resources and the one chosen comes back by its place: the words differ with the language.
     */
    fun ask(question: String, options: List<Int>): Int {
        val id = nextAsk.incrementAndGet()
        val f = CompletableFuture<Int>()
        asks[id] = f
        scope.launch(Dispatchers.Main) { items += ChatItem.Ask(id, question, options.map { ctx.getString(it) }) }
        if (stopping) f.complete(STOPPED)
        // ⚠ A question answered by [stop] is answered in the chat too: its buttons stayed live, and a tap on Delete or Save
        // first read "→ Delete" with nothing done. ⚠ Posted after the item itself, so it is there to settle.
        return try {
            val place = meter.waiting { f.get() }.takeIf { it in options.indices } ?: options.lastIndex
            scope.launch(Dispatchers.Main) { settle(id, place) }
            options[place]
        } finally {
            asks.remove(id)
        }
    }

    private fun settle(id: Int, place: Int) {
        val i = items.indexOfFirst { it is ChatItem.Ask && it.id == id && it.answer == null }
        if (i >= 0) items[i] = (items[i] as ChatItem.Ask).copy(answer = place)
    }

    /** The button at [place] of question [id] was tapped. */
    fun answer(id: Int, place: Int) {
        settle(id, place)
        asks[id]?.complete(place)
    }

    /** ⭐ Stops now: the model's answer is not waited for, a question waiting is answered Cancel, a render cancelled. */
    fun stop() {
        stopping = true
        asks.values.forEach { it.complete(STOPPED) }
        llm?.let { c -> scope.launch(Dispatchers.IO) { c.abort() } }
        runCatching { host.cancelRun() }
    }

    /** ⭐ Clear chat — the conversation and its attachments go; the setup stays. */
    fun newChat() {
        if (busy) return
        items.clear()
        agent = null
        before = null
        mode = null
        attached = null
        draft = ""
        attachments.clear()
        // ⚠ Every file the chat showed, not only what it sent: run pictures and a dropped attachment were kept forever.
        val n = states.incrementAndGet()
        cleanup = scope.launch(Dispatchers.IO) { store.clear(n) }
    }

    fun saveConfig(input: SetupInput) = changing {
        AgentConfig.save(ctx, input.provider, input.baseUrl, input.model, input.key, input.instructions)
        input.search?.let { AgentConfig.saveSearch(ctx, it.on, it.provider, it.key) }
        input.profileName?.trim()?.takeIf { it.isNotEmpty() }?.let { AgentConfig.saveProfile(ctx, it) }
    }

    fun removeSearchKey(provider: WebSearch.WebProvider) = changing { AgentConfig.removeSearchKey(ctx, provider) }

    fun useProfile(name: String) = changing { AgentConfig.useProfile(ctx, name) }

    /**
     * ⚠ [write] a setup, then start a new conversation only when it is another one: Save with nothing changed, or to give
     * the setup a name, made the model forget the chat still on the screen. ⚠ The key by its value: the same one typed again
     * is sealed to other bytes.
     */
    private fun changing(write: () -> Unit) {
        val before = AgentConfig.load(ctx).withoutSearch() to AgentConfig.key(ctx)
        write()
        reload(sameSetup = before == (AgentConfig.load(ctx).withoutSearch() to AgentConfig.key(ctx)))
    }

    fun deleteProfile(name: String) {
        AgentConfig.deleteProfile(ctx, name)
        profiles = AgentConfig.profiles(ctx)
    }

    private fun reload(sameSetup: Boolean) {
        config = AgentConfig.load(ctx)
        profiles = AgentConfig.profiles(ctx)
        // ⚠ A new provider, model or instructions starts a new conversation: the old one's tool
        // calls were made in another model's format, under other instructions.
        if (!sameSetup) { agent = null; before = null; keep() }
        // ⚠ The saved key may be another one now: each list is fetched again at its next focus, and a
        // fetch still running for the old key is dropped when it lands.
        loadedFor.clear()
        loading = null
        modelsLoading = false
    }

    /**
     * ⭐ The provider's model list for the search box, fetched ONCE per provider, address and key
     * ([listFor]), when the box first takes focus, then filtered locally as the person types (no
     * request per keystroke). [typedKey] is a key typed but not yet saved.
     * ⚠ Review round 2, network-clients-5: kept per provider alone, a changed Other address still
     * offered the old server's models, and a new OpenRouter key the old key's chat-only filter.
     */
    fun loadModels(provider: Provider, baseUrl: String, typedKey: String?) {
        val url = AgentConfig.addressOf(provider, baseUrl)
        val wanted = listFor(url, typedKey)
        val running = loading?.takeIf { it.first == provider }?.second
        if (!needsFetch(models.containsKey(provider), loadedFor[provider], running, wanted)) return
        models.remove(provider)
        loadedFor.remove(provider)
        // ⚠ A slow fetch for another address (a LAN host's connect timeout) no longer blocks this one:
        // it runs on, and its list is dropped when it lands ([loading] is this request then).
        val request = provider to wanted
        loading = request
        modelsError = null
        modelsLoading = true
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    // ⚠ The stored key only for the provider and address it was saved for ([AgentConfig.keyFor]).
                    val key = typedKey?.takeIf { it.isNotBlank() } ?: AgentConfig.keyFor(ctx, provider, baseUrl)
                    LlmClient(url, key, "", refusal = { lanRefusal(url) })
                        .models(chatOnly = provider == Provider.OPENROUTER)
                }
            }
            if (loading !== request) return@launch
            loading = null
            modelsLoading = false
            r.onSuccess { models[provider] = it; loadedFor[provider] = wanted }.onFailure { modelsError = said(it.message, (it as? LlmError)?.said) }
        }
    }

    /**
     * ⭐ OpenRouter's credit refusals (HTTP 402: "requires more credits", "would exceed your available
     * credits given your current in-flight requests") said in the person's words, with what to do;
     * the provider's own sentence stays under it. Measured 2026-10-12: a key with no credits gets a
     * few cents of leeway, then every paid model refuses, and only credits or a free model help.
     */
    private fun explained(item: ChatItem): ChatItem {
        if (item is ChatItem.Assistant) return ChatItem.Assistant(com.abrah.nightmare.ui.withoutPictures(item.text))
        if (item !is ChatItem.Error || config.provider != Provider.OPENROUTER) return item
        if ("(HTTP 402)" !in item.text || "image or video output" in item.text) return item
        return ChatItem.Error(ctx.getString(com.abrah.nightmare.R.string.agent_openrouter_credits) + "\n\n" + item.text)
    }

    /** ⭐ [said] in the person's language; [english] where a sentence is somebody else's (a provider's refusal). */
    private fun said(english: String?, said: Said?): String? = said?.let { ctx.getString(it.text, *it.args) } ?: english

    private fun client(): ChatModel {
        if (config.provider == Provider.PHONE) return PhoneChatModel(ctx) { stopping }
        val url = config.baseUrl
        return LlmClient(
            url, AgentConfig.key(ctx), config.model, capReply = config.provider == Provider.OPENROUTER,
            refusal = { lanRefusal(url) },
            stopped = { stopping },
        )
    }

    private fun lanRefusal(url: String): String? =
        if (com.abrah.nightmare.LocalNetwork.blocked(ctx, url)) ctx.getString(com.abrah.nightmare.R.string.lan_blocked) else null

    private fun language() = ctx.resources.configuration.locales[0].displayLanguage

    companion object {
        /** No button: the chat's Stop answered. */
        private const val STOPPED = -1

        /**
         * ⚠ Pure: what a model list is fetched for, the address and the key typed (only its hash is kept; "saved" for the
         * stored key, which changes only through a save, and a save clears [loadedFor]).
         */
        internal fun listFor(url: String, typedKey: String?): String =
            url.trim().trimEnd('/') + "|" + (typedKey?.takeIf { it.isNotBlank() }?.hashCode()?.toString() ?: "saved")

        /**
         * ⚠ Pure: whether a focus fetches the list tagged [wanted]. Not when that list is shown ([have], fetched for
         * [loadedFor]) or is the fetch running now ([running]); another address, key or a cleared [loadedFor] fetches.
         */
        internal fun needsFetch(have: Boolean, loadedFor: String?, running: String?, wanted: String): Boolean =
            wanted != running && !(have && loadedFor == wanted)
    }
}
