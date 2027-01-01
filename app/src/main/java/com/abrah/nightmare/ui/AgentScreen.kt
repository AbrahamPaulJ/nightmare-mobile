package com.abrah.nightmare.ui

import com.abrah.nightmare.ui.StudioButton
import com.abrah.nightmare.ui.StudioOutlinedButton
import com.abrah.nightmare.ui.StudioTextButton
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.R
import com.abrah.nightmare.agent.AgentConfig
import com.abrah.nightmare.agent.AgentMode
import com.abrah.nightmare.agent.ChatItem
import com.abrah.nightmare.agent.Provider
import com.abrah.nightmare.agent.SearchInput
import com.abrah.nightmare.agent.SetupInput
import com.abrah.nightmare.agent.WebSearch.WebProvider
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.material.icons.filled.Delete
import com.abrah.nightmare.canvas.RunLogState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** ⭐ Everything the agent's panel shows — hoisted, the session owns it. */
class AgentUi(
    val items: List<ChatItem>,
    val busy: Boolean,
    val config: AgentConfig,
    val mode: AgentMode?,
    /** The provider's model ids once loaded (`AgentSession.loadModels`), per provider. */
    val models: Map<Provider, List<String>>,
    val modelsLoading: Boolean,
    val modelsError: String?,
    /** ⭐ The canvas's run log while a Run is going — drawn live at the foot of the chat. */
    val runLog: RunLogState?,
    /** ⭐ The named setups (`AgentConfig.profiles`). */
    val profiles: List<String> = emptyList(),
    /** ⭐ The picture waiting to go with the next message (a file), or null. */
    val attached: String? = null,
    /** ⭐ The words in the message box (`AgentSession.draft`). */
    val draft: String = "",
    /** ⭐ A LoRA the agent is downloading (`download_lora`): its name and live progress, or null. */
    val download: Pair<String, com.abrah.nightmare.ModelInstaller.Progress>? = null,
    /** ⭐ The model on this phone is offered as a provider ([com.abrah.nightmare.vlm.PhoneChat.offered]). */
    val phoneModel: Boolean = false,
    /** ⭐ The chat model at work (`AgentSession.atWork`). */
    val atWork: String? = null,
)

/** ⭐ What the panel can ask the session to do. */
class AgentActions(
    /** False = not sent: the box keeps the words. */
    val onSend: (String) -> Boolean = { true },
    val onDraft: (String) -> Unit = {},
    val onStop: () -> Unit = {},
    val onNewChat: () -> Unit = {},
    val onMode: (AgentMode?) -> Unit = {},
    /** A question's id and the place of the button tapped. */
    val onAnswer: (Int, Int) -> Unit = { _, _ -> },
    val onSaveConfig: (SetupInput) -> Unit = {},
    val onLoadModels: (Provider, String, String?) -> Unit = { _, _, _ -> },
    val onUseProfile: (String) -> Unit = {},
    val onDeleteProfile: (String) -> Unit = {},
    val onRemoveSearchKey: (WebProvider) -> Unit = {},
    val onAttach: (String) -> Unit = {},
    val onDetach: () -> Unit = {},
    /** ⭐ Cancel on the download card — the installers' one cancel. */
    val onCancelDownload: () -> Unit = {},
)

/**
 * ⭐⭐ The Agent VIEW (the user's three views, 2026-10-08 — it was a panel over the canvas, which
 * fought the keyboard and covered Run): the header, then the setup (until a provider, a model and
 * a key are saved, and again from the ⚙) or the chat. Hoisted; also what the goldens draw.
 */
@Composable
fun AgentScreen(
    ui: AgentUi,
    act: AgentActions,
    modifier: Modifier = Modifier,
    /** ⭐ The canvas's own frames for its pictures and its Run. Null (a test) draws the picture alone. */
    frames: com.abrah.nightmare.canvas.ChatFrames? = null,
) {
    var setup by rememberSaveable { mutableStateOf(!ui.config.ready) }
    var clearing by remember { mutableStateOf(false) }
    // ⭐ A setup that is not ready (no key, no model) shows the setup, never an empty chat that cannot send.
    LaunchedEffect(ui.config.ready) { if (!ui.config.ready) setup = true }
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.agent_title), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.weight(1f))
            if (!setup) {
                // ⭐ Clear chat — the conversation and its attachments; the setup stays.
                // ⚠ Behind the one confirm (`docs/UI.md` §8.2): it deletes the attachments too.
                HintIconButton(onClick = { clearing = true }, hint = stringResource(R.string.agent_clear_chat), enabled = !ui.busy && ui.items.isNotEmpty()) {
                    Icon(Icons.Filled.Delete, contentDescription = null)
                }
                if (clearing) {
                    ConfirmDelete(
                        title = stringResource(R.string.agent_clear_chat_title),
                        body = stringResource(R.string.agent_clear_chat_body),
                        onConfirm = act.onNewChat,
                        onDismiss = { clearing = false },
                    )
                }
            }
            HintIconButton(onClick = { setup = !setup || !ui.config.ready }, hint = stringResource(R.string.agent_setup)) {
                Icon(Icons.Filled.Settings, contentDescription = null)
            }
        }
        if (setup) {
            AgentSetup(ui, act) { input ->
                act.onSaveConfig(input)
                setup = false
            }
        } else {
            // ⭐ Abraham, 2026-12-31: "if local model chosen add small warning at top".
            if (ui.config.provider == Provider.PHONE) Text(
                stringResource(R.string.chat_phone_slow), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            )
            AgentChat(ui, act, frames, Modifier.weight(1f))
        }
    }
}

@Composable
private fun AgentChat(ui: AgentUi, act: AgentActions, frames: com.abrah.nightmare.canvas.ChatFrames?, modifier: Modifier) {
    val list = rememberLazyListState()
    val live = ui.runLog?.takeIf { it.running && frames?.running != null }
    // ⭐ Consecutive tool calls fold into ONE row per turn (Violet Studio's accordion).
    val blocks = chatBlocks(ui.items)
    val took = ui.items.lastOrNull { it is ChatItem.Took }
    // ⭐ One share for one request: a failed one's is on its error, with the same steps in it.
    val failed = took != null && (ui.items.getOrNull(ui.items.indexOfLast { it === took } - 1) as? ChatItem.Error)?.log != null
    // ⭐⭐ Follow the chat only while the person is at its end (the user, 2026-10-09: it force-
    // scrolled away from what they were reading). A drag up stops following; reaching the end again,
    // or sending, resumes it. What arrives meanwhile is counted on a pill instead.
    var follow by remember { mutableStateOf(true) }
    var shown by remember { mutableIntStateOf(blocks.size) }
    var firstUnseen by remember { mutableStateOf<Int?>(null) }
    val dragging by list.interactionSource.collectIsDraggedAsState()
    val blockCount by rememberUpdatedState(blocks.size)
    LaunchedEffect(list) {
        snapshotFlow { dragging to list.canScrollForward }.collect { (drag, more) ->
            if (!more) {
                follow = true
                firstUnseen = null
                shown = blockCount
            } else if (drag) follow = false
        }
    }
    LaunchedEffect(ui.items.size, live?.lines?.size, ui.busy) {
        if (follow || ui.items.lastOrNull() is ChatItem.User) {
            follow = true
            firstUnseen = null
            shown = blocks.size
            val extra = (if (live != null) 1 else 0) + (if (ui.busy) 1 else 0)
            val last = blocks.size - 1 + extra + (if (ui.items.isEmpty()) 1 else 0)
            if (last >= 0) list.animateScrollToItem(last)
        } else if (blocks.size > shown && firstUnseen == null) {
            firstUnseen = shown
        }
    }
    val scope = rememberCoroutineScope()
    Column(modifier.fillMaxWidth().padding(top = 4.dp)) {
      Box(Modifier.weight(1f).fillMaxWidth()) {
        LazyColumn(Modifier.fillMaxSize(), state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // ⚠ No start cards (2026-10-09) and no example prompts (2026-10-10): an empty chat is
            // empty — the agent reads whether to run from the wording (`AgentTools.systemPrompt`).
            itemsIndexed(blocks, key = { _, b -> b.key }) { _, b ->
                when (b) {
                    is ChatBlock.One -> ChatRow(b.item, act, frames, last = b.item === took && !failed)
                    is ChatBlock.Tools -> ToolGroup(b.tools)
                }
            }
            // ⭐ The run as its Output's page shows it ([com.abrah.nightmare.canvas.ChatRun]).
            if (live != null) item { frames?.running?.invoke() }
            // ⭐⭐ A LoRA download the agent started shows the Models card's progress — bytes, bar,
            // phase, Cancel (the user, 2026-10-10: only an endless bar said anything was happening).
            ui.download?.let { (name, p) ->
                item(key = "download") {
                    DownloadCard(
                        title = name, emphasised = false, status = com.abrah.nightmare.phaseText(androidx.compose.ui.platform.LocalContext.current, p.phase), detail = stringResource(R.string.agent_downloading_lora),
                        progress = p,
                    ) { StudioOutlinedButton(onClick = act.onCancelDownload) { Text(stringResource(R.string.cancel)) } }
                }
            }
            if (ui.busy && live == null && ui.download == null) item {
                // ⭐ An update of the engine comes first, once ([com.abrah.nightmare.vlm.VlmEngine.update]); the message goes on by itself.
                val coming by com.abrah.nightmare.vlm.VlmEngine.coming.collectAsState()
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (coming != null) Text(stringResource(R.string.prompt_engine_coming), style = MaterialTheme.typography.bodyMedium)
                    else ui.atWork?.let { WorkLine(it) }
                    StudioLinearProgress(coming?.let { p -> { p.fraction } }, Modifier.fillMaxWidth())
                }
            }
        }
        // ⭐ "N new messages" — a tap goes to the FIRST of them, not the end.
        firstUnseen?.let { from ->
            // ⚠ The time under an answer is no message.
            val n = blocks.drop(from).count { it !is ChatBlock.One || it.item !is ChatItem.Took }
            if (n > 0) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp)) {
                Pill(pluralStringResource(R.plurals.agent_new_messages, n, n), selected = true) {
                    firstUnseen = null
                    shown = blocks.size
                    scope.launch { list.animateScrollToItem(from) }
                }
            }
        }
      }
        // ⭐ A picture to go with the message — the harness describes and tags it on the phone.
        ui.attached?.let { path ->
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(56.dp).clip(RoundedCornerShape(8.dp))) { ChatPicture(path) }
                HintIconButton(onClick = act.onDetach, hint = stringResource(R.string.agent_detach)) {
                    Icon(Icons.Filled.Close, contentDescription = null)
                }
            }
        }
        val pick = com.abrah.nightmare.canvas.rememberImagePick(onPicked = act.onAttach)
        // ⭐ The composer (Violet Studio): one rounded field — attach, the text, a round violet Send
        // (Stop while it works).
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant).padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HintIconButton(onClick = pick, hint = stringResource(R.string.agent_attach), enabled = !ui.busy) {
                Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            androidx.compose.material3.TextField(
                value = ui.draft,
                onValueChange = act.onDraft,
                placeholder = { Text(stringResource(R.string.agent_input_hint)) },
                maxLines = 5,
                colors = androidx.compose.material3.TextFieldDefaults.colors(
                    focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    disabledContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                ),
                modifier = Modifier.weight(1f).flingStaysInside(),
            )
            val canSend = ui.draft.isNotBlank() || ui.attached != null
            HintFilledIconButton(
                hint = stringResource(if (ui.busy) R.string.agent_stop else R.string.agent_send),
                onClick = { if (ui.busy) act.onStop() else if (act.onSend(ui.draft)) act.onDraft("") },
                enabled = ui.busy || canSend,
                modifier = Modifier.size(44.dp),
            ) {
                if (ui.busy) Icon(StopIcon, contentDescription = null, modifier = Modifier.size(18.dp))
                else Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/** ⭐ What the chat draws: a single item, or a turn's consecutive tool calls as one group. */
internal sealed interface ChatBlock {
    val key: String
    data class One(val item: ChatItem, override val key: String) : ChatBlock
    data class Tools(val tools: List<ChatItem.Tool>, override val key: String) : ChatBlock
}

/** ⭐ Pure: consecutive [ChatItem.Tool]s become one [ChatBlock.Tools]. Keys stay stable as the chat grows. */
internal fun chatBlocks(items: List<ChatItem>): List<ChatBlock> {
    val out = mutableListOf<ChatBlock>()
    var run = mutableListOf<ChatItem.Tool>()
    var runStart = 0
    items.forEachIndexed { i, it ->
        if (it is ChatItem.Tool) {
            if (run.isEmpty()) runStart = i
            run += it
        } else {
            if (run.isNotEmpty()) { out += ChatBlock.Tools(run, "t$runStart"); run = mutableListOf() }
            out += ChatBlock.One(it, "i$i")
        }
    }
    if (run.isNotEmpty()) out += ChatBlock.Tools(run, "t$runStart")
    return out
}

/**
 * ⭐⭐ A turn's tools as one collapsible row — "3 tools completed", or how many failed — expanded
 * to each call and its summary. ⚠ Collapsed by default; a failed group opens itself so the
 * failure is seen.
 */
@Composable
private fun ToolGroup(tools: List<ChatItem.Tool>) {
    val failed = tools.count { !it.ok }
    // ⚠ Keyed on nothing but its place in the list (the block's key, via `itemsIndexed`): keyed on the tool
    // COUNT, an expanded group snapped shut whenever the next call joined it. A failure opens it ONCE.
    var open by rememberSaveable { mutableStateOf(failed > 0) }
    LaunchedEffect(failed > 0) { if (failed > 0) open = true }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable { open = !open }.padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (failed == 0) Icons.Filled.Check else Icons.Filled.Close, contentDescription = null,
                tint = if (failed == 0) MaterialTheme.studio.success else MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (failed == 0) pluralStringResource(R.plurals.agent_tools_done, tools.size, tools.size)
                else stringResource(R.string.agent_tools_failed, tools.size, failed),
                style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f),
            )
            Icon(if (open) ChevronUpIcon else ChevronDownIcon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
        if (open) {
            for (t in tools) {
                Row(verticalAlignment = Alignment.Top) {
                    Icon(
                        if (t.ok) Icons.Filled.Check else Icons.Filled.Close, contentDescription = null,
                        tint = if (t.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 2.dp).size(14.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        t.name + if (t.summary.isNotBlank()) " · " + t.summary else "",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChatRow(item: ChatItem, act: AgentActions, frames: com.abrah.nightmare.canvas.ChatFrames?, last: Boolean) {
    when (item) {
        is ChatItem.User -> if (item.text.isNotBlank()) UserMessage(item.text)
        is ChatItem.Assistant -> AgentMessage(item.text)
        // ⚠ Tools are drawn by [ToolGroup]; a lone one never reaches here.
        is ChatItem.Tool -> Unit
        is ChatItem.Picture -> if (item.image != null && frames != null) frames.picture(item) else ChatPicture(item.path)
        is ChatItem.Took -> TookLine(item, last)
        is ChatItem.Error -> ErrorNotice(item.text, log = item.log?.let { l -> { l } })
        is ChatItem.Log -> Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp),
        ) {
            for (l in item.lines.takeLast(8)) {
                Text(l, style = MeasureTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        is ChatItem.Ask -> Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.studio.warning.copy(alpha = 0.10f)).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(item.question, style = MaterialTheme.typography.bodyMedium)
            if (item.answer == null) {
                // ⚠ Wraps: three buttons are wider than a narrow phone in some languages.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // ⚠ The safe option first and the action last, where the thumb lands — §8.1's order.
                    item.options.asReversed().forEachIndexed { i, o ->
                        val place = item.options.lastIndex - i
                        if (place == 0) {
                            StudioButton(onClick = { act.onAnswer(item.id, place) }) { Text(o) }
                        } else {
                            StudioOutlinedButton(onClick = { act.onAnswer(item.id, place) }) { Text(o) }
                        }
                    }
                }
            } else {
                Text("→ " + item.options.getOrNull(item.answer).orEmpty(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * ⭐ What the request took, under its answer: the whole time, and without the pictures when it made some (Abraham, 2026-12-31). The [last] one has
 * the log too, in the Run bar's own box.
 */
@Composable
private fun TookLine(took: ChatItem.Took, last: Boolean) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    val all = com.abrah.nightmare.canvas.formatMs(took.ms)
    Text(
        took.withoutMs?.let {
            val words = if (took.clips > 0) R.string.chat_took_run else if (took.pictures > 1) R.string.chat_took_pictures else R.string.chat_took_picture
            stringResource(words, all, com.abrah.nightmare.canvas.formatMs(it))
        } ?: all,
        style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f).padding(start = MESSAGE_PAD, end = 8.dp),
    )
    if (last) com.abrah.nightmare.canvas.LogAndShare(took.log, more = took.runs, moreLabel = R.string.chat_log_runs)
}

/** ⭐ [model] at work: the name is cut where it has no room, never the word after it. */
@Composable
private fun WorkLine(model: String) = Row(Modifier.fillMaxWidth()) {
    Text(model, Modifier.weight(1f, fill = false), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    Text(" · " + stringResource(R.string.status_working), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
}

/** ⭐ The person's message: a violet bubble on the right, with Copy under it. */
@Composable
private fun UserMessage(text: String) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier
                .widthIn(max = 320.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.primaryContainer)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        )
        CopyAction(text)
    }
}

/** ⭐ The agent's message: Markdown on a plum card, its text selectable, with Copy under it. */
@Composable
private fun AgentMessage(text: String) {
    Column(Modifier.fillMaxWidth()) {
        androidx.compose.foundation.text.selection.SelectionContainer {
            MarkdownText(
                text,
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant).padding(MESSAGE_PAD),
            )
        }
        CopyAction(text, Modifier.padding(start = MESSAGE_PAD - 8.dp)) // ⚠ 8: its icon stands that far inside its target.
    }
}

/** ⚠ Decoded off the main thread, and smaller: a camera photo can be 4000 px ([com.abrah.nightmare.ImageStore.forChat]). */
@Composable
private fun ChatPicture(path: String) {
    val bmp by produceState<ImageBitmap?>(null, path) {
        value = withContext(Dispatchers.IO) { com.abrah.nightmare.ImageStore.forChat(java.io.File(path))?.asImageBitmap() }
    }
    bmp?.let {
        Image(it, contentDescription = null, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)))
    }
}

/**
 * ⭐ Provider ([com.abrah.nightmare.canvas.Chooser]), address (Other only), key, and the model —
 * a SEARCH BOX (the user's call, 2026-10-08): the provider's list is fetched once, when the box
 * first takes focus, and filtered locally as the person types; suggestions show only while it
 * has focus. ⚠ The key field is never filled back: a saved key shows as "saved".
 */
@Composable
internal fun AgentSetup(ui: AgentUi, act: AgentActions, onSave: (SetupInput) -> Unit) {
    val config = ui.config
    // ⚠⚠ Keyed on the CONFIG, like [instructions]: tapping a saved setup reloads it, and unkeyed fields kept
    // showing the old provider and model, which Save then wrote over the setup just applied.
    // ⚠ Without its web search: a search key removed in the form must not empty the rest of it.
    val setup = remember(config) { config.withoutSearch() }
    var provider by remember(setup) { mutableStateOf(config.provider) }
    var base by remember(setup) { mutableStateOf(config.baseUrl) }
    var key by remember(setup) { mutableStateOf("") }
    var model by remember(setup) { mutableStateOf(config.model) }
    var instructions by remember(setup) { mutableStateOf(config.instructions) }
    var webSearch by remember(setup, config.webSearch) { mutableStateOf(config.webSearch) }
    var searchProvider by remember(setup, config.searchProvider) { mutableStateOf(config.searchProvider) }
    var searchKey by remember(setup, config.searchKeys) { mutableStateOf("") }
    var profileName by remember { mutableStateOf("") }
    // ⚠ A saved setup holds its API key: forgetting one asks first (`docs/UI.md` §8.2).
    var forgetting by remember { mutableStateOf<String?>(null) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // ⭐ A server on the Wi-Fi needs Android 17's permission first ([com.abrah.nightmare.LocalNetwork]); then its models are listed.
    val askLan = rememberLanAsk { act.onLoadModels(provider, base, key.ifBlank { null }) }
    fun needsLan() = provider == Provider.CUSTOM && com.abrah.nightmare.LocalNetwork.blocked(ctx, AgentConfig.addressOf(provider, base))
    forgetting?.let { name ->
        ConfirmDelete(
            title = stringResource(R.string.agent_profile_delete_title, name),
            body = stringResource(R.string.agent_profile_delete_body),
            onConfirm = { act.onDeleteProfile(name) },
            onDismiss = { forgetting = null },
        )
    }
    var modelFocus by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val uri = LocalUriHandler.current
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val phone = provider == Provider.PHONE
        NameWithInfo(
            stringResource(if (phone) R.string.chat_phone_note_short else R.string.agent_note_short),
            stringResource(if (phone) R.string.chat_phone_note else R.string.agent_note), style = NoteTextStyle,
        )
        // ⭐ Saved setups — tap one to use it, ✕ to forget it (the user's call, 2026-10-08).
        if (ui.profiles.isNotEmpty()) {
            Text(stringResource(R.string.agent_profiles), style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                for (name in ui.profiles) {
                    Pill(name, false) { act.onUseProfile(name) }
                    HintIconButton(onClick = { forgetting = name }, hint = stringResource(R.string.agent_profile_delete, name), modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
        val phoneName = stringResource(R.string.agent_provider_phone)
        val providers = providersOffered(ui.phoneModel, provider)
            .map { it to if (it == Provider.PHONE) phoneName else it.label }
        com.abrah.nightmare.canvas.Chooser(
            label = stringResource(R.string.agent_provider),
            hint = null,
            options = providers.map { it.second },
            current = providers.first { it.first == provider }.second,
            onPick = { label ->
                providers.firstOrNull { it.second == label }?.first?.takeIf { it != provider }?.let {
                    // ⚠⚠ A key typed for one provider never goes along: a tap on the Model box sent it to the next one's address.
                    key = ""
                    val filled = setupOf(it, config, base)
                    provider = it
                    base = filled.baseUrl
                    model = filled.model
                }
            },
        )
        if (provider == Provider.CUSTOM) {
            StudioTextField(
                value = base, onValueChange = { base = it.trim() }, singleLine = true,
                label = { Text(stringResource(R.string.agent_base_url)) },
                placeholder = { Text("http://192.168.0.10:8080/v1") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        // ⭐ The phone's model has no key and no list to pick from: it is one download.
        if (!phone) StudioTextField(
            value = key, onValueChange = { key = it.trim() }, singleLine = true,
            label = { Text(stringResource(R.string.agent_key)) },
            placeholder = { if (config.keySavedFor(provider, base)) Text(stringResource(R.string.agent_key_saved)) },
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        provider.keyPage?.let { page ->
            StudioTextButton(onClick = { runCatching { uri.openUri(page) } }) { Text(stringResource(R.string.agent_get_key, provider.label)) }
        }
        if (!phone) StudioTextField(
            value = model, onValueChange = { model = it.trim() }, singleLine = true,
            label = { Text(stringResource(R.string.agent_model)) },
            placeholder = { Text(stringResource(R.string.agent_model_search)) },
            modifier = Modifier.fillMaxWidth().onFocusChanged { f ->
                modelFocus = f.isFocused
                if (f.isFocused) { if (needsLan()) askLan() else act.onLoadModels(provider, base, key.ifBlank { null }) }
            },
        )
        if (modelFocus && !phone) {
            val all = ui.models[provider]
            when {
                ui.modelsLoading && all == null -> Text(stringResource(R.string.agent_models_loading), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                all == null -> ui.modelsError?.let { ErrorNotice(it) }
                else -> {
                    val shown = all.filter { model.isBlank() || it.contains(model, ignoreCase = true) }.take(MAX_SUGGESTIONS)
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 260.dp).clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant).verticalScroll(rememberScrollState()),
                    ) {
                        if (shown.isEmpty()) {
                            Text(stringResource(R.string.agent_models_none), style = NoteTextStyle, modifier = Modifier.padding(12.dp))
                        }
                        for (id in shown) {
                            Text(
                                id,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.fillMaxWidth().clickable { model = id; focus.clearFocus() }.padding(horizontal = 12.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
            }
        }
        // ⭐ The person's own instructions, added to the agent's — style, language, what to allow.
        StudioTextField(
            value = instructions, onValueChange = { instructions = it },
            label = { Text(stringResource(R.string.agent_instructions)) },
            placeholder = { Text(stringResource(R.string.agent_instructions_hint)) },
            minLines = 3, maxLines = 8,
            modifier = Modifier.fillMaxWidth(),
        )
        // ⚠ Not for the model on this phone: it is not told of the web search ([AgentConfig.searchNow]).
        if (!phone) SearchSetup(config, webSearch, { webSearch = it }, searchProvider, { searchProvider = it; searchKey = "" }, searchKey, { searchKey = it }, act.onRemoveSearchKey)
        StudioTextField(
            value = profileName, onValueChange = { profileName = it }, singleLine = true,
            label = { Text(stringResource(R.string.agent_profile_name)) },
            modifier = Modifier.fillMaxWidth(),
        )
        StudioButton(
            onClick = { onSave(SetupInput(provider, base, if (phone) com.abrah.nightmare.vlm.PhoneChat.label else model, key.ifBlank { null }, instructions, profileName.ifBlank { null }, search = if (phone) null else SearchInput(webSearch, searchProvider, searchKey.takeIf { webSearch && it.isNotBlank() }))) },
            // ⚠ A cloud provider needs a key, typed now or saved before: without one the setup closed
            // and every Send was refused in silence, the box clearing (the user, 2026-10-12).
            enabled = canSaveSetup(provider, base, model, key, ui.config) && (phone || canSaveSearch(webSearch, searchProvider, searchKey, ui.config)),
        ) { Text(stringResource(R.string.save)) }
    }
}

/** ⭐ The web search of the setup: the switch, the service, its key, and who gets what. A key is the person's own, one for each service. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchSetup(
    config: AgentConfig, on: Boolean, onSwitch: (Boolean) -> Unit, service: WebProvider, onService: (WebProvider) -> Unit,
    key: String, onKey: (String) -> Unit, onRemoveKey: (WebProvider) -> Unit,
) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    val uri = LocalUriHandler.current
    var removing by remember { mutableStateOf<WebProvider?>(null) }
    removing?.let { gone ->
        ConfirmDelete(
            title = stringResource(R.string.agent_search_key_delete_title, gone.label),
            body = stringResource(R.string.agent_search_key_delete_body, gone.label),
            onConfirm = { onRemoveKey(gone) },
            onDismiss = { removing = null },
        )
    }
    SwitchRow(
        label = stringResource(R.string.agent_web_search),
        hint = stringResource(R.string.agent_web_search_hint),
        checked = on, onChange = onSwitch,
        note = if (on) stringResource(R.string.agent_web_search_note, service.label) else null,
    )
    if (!on) return@Column
    com.abrah.nightmare.canvas.Chooser(
        label = stringResource(R.string.agent_search_provider), hint = null,
        options = WebProvider.entries.map { it.label }, current = service.label,
        onPick = { label -> WebProvider.entries.firstOrNull { it.label == label && it != service }?.let(onService) },
    )
    val saved = service in config.searchKeys
    StudioTextField(
        value = key, onValueChange = { onKey(it.trim()) }, singleLine = true,
        label = { Text(stringResource(R.string.agent_search_key)) },
        placeholder = { if (saved) Text(stringResource(R.string.agent_key_saved)) },
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth(),
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StudioTextButton(onClick = { runCatching { uri.openUri(service.keyPage) } }) { Text(stringResource(R.string.agent_get_key, service.label)) }
        if (saved) StudioTextButton(onClick = { removing = service }, colors = dangerOutlinedColors()) { Text(stringResource(R.string.agent_search_key_delete)) }
    }
}

/** ⭐ Web search is saved only with a key for its service, typed now or saved before. */
internal fun canSaveSearch(on: Boolean, service: WebProvider, key: String, saved: AgentConfig): Boolean =
    !on || key.isNotBlank() || service in saved.searchKeys

/**
 * ⭐ Whether the setup can be saved. ⚠ Audit A13-3: a saved key counts only for the provider (and address) it was saved for. It
 * counted for any, so Save on another cloud provider with the key box empty was live; saving a new provider with no
 * key removes the stored one (a rule that is right), and the working key was gone. Some providers show a key once.
 */
internal fun canSaveSetup(provider: Provider, base: String, model: String, key: String, saved: AgentConfig): Boolean =
    provider == Provider.PHONE || model.isNotBlank() && (provider != Provider.CUSTOM || base.isNotBlank()) &&
        (provider == Provider.CUSTOM || key.isNotBlank() || saved.keySavedFor(provider, base))

/**
 * ⭐ Pure: what the form holds once [chosen] is picked: the setup in use when it is its provider, else the one the phone's model
 * took the place of. ⚠ A look at another provider emptied the model, and left that one's address in the box of a server at home.
 */
internal fun setupOf(chosen: Provider, config: AgentConfig, base: String): AgentConfig.Cloud {
    if (chosen == config.provider) return AgentConfig.Cloud(chosen, config.baseUrl, config.model)
    val before = config.before?.takeIf { it.provider == chosen }
    return AgentConfig.Cloud(
        chosen, chosen.baseUrl.ifBlank { if (chosen != Provider.CUSTOM) "" else before?.baseUrl ?: base }, before?.model.orEmpty(),
    )
}

/** ⭐ Pure: the phone's model only where it runs ([phoneModel]), or where a setup already names it. */
internal fun providersOffered(phoneModel: Boolean, current: Provider): List<Provider> =
    Provider.entries.filter { it != Provider.PHONE || phoneModel || current == it }

/** Where a message's words start, and what stands under them. */
private val MESSAGE_PAD = 14.dp
private const val MAX_SUGGESTIONS = 40

/**
 * ⭐ The half-written message ([read], [write]) goes with the screen's saved state: Android ends an app in the background, and the words were
 * gone when it opened again. ⚠ For the whole screen, not in the Chat: the Chat may not be the view that opens.
 */
@Composable
internal fun KeptDraft(read: () -> String, write: (String) -> Unit) {
    rememberSaveable(saver = androidx.compose.runtime.saveable.Saver<Unit, String>(save = { read() }, restore = { write(it) })) { }
}
