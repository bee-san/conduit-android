package app.conduit.android.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.WorkHistory
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.conduit.android.data.Attachment
import app.conduit.android.data.AttachmentKind
import app.conduit.android.data.AttachmentStaging
import app.conduit.android.data.AttachmentTypePolicy
import app.conduit.android.data.BusyInputMode
import app.conduit.android.data.ChatDeviceSettings
import app.conduit.android.data.ComposerAction
import app.conduit.android.data.ComposerSendChoice
import app.conduit.android.data.DiagLog
import app.conduit.android.data.PastedText
import app.conduit.android.data.StageResult
import app.conduit.android.data.attachmentSizeClass
import app.conduit.android.data.composerSendChoices
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.proto.BotMode
import app.conduit.android.proto.BotProfile
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.AppearanceSettings
import app.conduit.android.ui.theme.ClampedFontScale
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitBackdrop
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitDropdownMenu
import app.conduit.android.ui.theme.ConduitMotion
import app.conduit.android.ui.theme.ConduitRadius
import app.conduit.android.ui.theme.ConduitSheetHeader
import app.conduit.android.ui.theme.V2VoiceBars
import app.conduit.android.ui.theme.conduitPressable
import app.conduit.android.ui.theme.rememberReduceMotion
import app.conduit.android.voice.ComposerDictation
import coil3.compose.AsyncImage
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The agent the composer's placeholder names: the bot whose chat is open.
 */
internal object ComposerPlaceholder {
    fun agentName(profile: String?, roster: List<BotProfile>): String {
        val shown = profile?.trim().orEmpty()
        if (shown.isEmpty() || BotMode.isDefaultProfile(shown)) {
            val defaultBot = roster.firstOrNull { it.isDefault || BotMode.isDefaultProfile(it.name) }
            return defaultBot?.let(::defaultBotName) ?: ChatViewModel.AGENT_NAME
        }
        roster.firstOrNull { it.name.equals(shown, ignoreCase = true) }?.let { bot ->
            return if (bot.isDefault || BotMode.isDefaultProfile(bot.name)) {
                defaultBotName(bot)
            } else {
                bot.displayLabel
            }
        }
        return shown.replaceFirstChar { it.uppercase() }
    }

    private fun defaultBotName(bot: BotProfile): String {
        val title = bot.botTitle?.trim().orEmpty()
        if (title.isNotEmpty() && !BotMode.isDefaultProfile(title)) return title
        val display = bot.displayName.trim()
        if (display.isNotEmpty() && !BotMode.isDefaultProfile(display)) return display
        if (!BotMode.isDefaultProfile(bot.name)) return bot.displayLabel
        return ChatViewModel.AGENT_NAME
    }
}

/**
 * How the composer lays itself out: resting, the field and its controls share one row;
 * in use, the field spans the card and the controls wait in a row below.
 */
internal object ComposerLayoutPolicy {
    /** The visual gap between two 32 pt round controls. */
    val CONTROL_SPACING = 12.dp

    fun rests(
        hasText: Boolean,
        hasFocus: Boolean,
        hasReply: Boolean,
        action: ComposerAction,
        hasAttachments: Boolean = false,
        isDictating: Boolean = false,
    ): Boolean =
        !hasText && !hasFocus && !hasReply && !hasAttachments && !isDictating &&
            action != ComposerAction.Steer &&
            action != ComposerAction.Interrupt &&
            action != ComposerAction.Queue
}

/**
 * Tracks external `text` updates against in-flight local [BasicTextField] edits so asynchronous
 * `StateFlow` collection (`collectAsStateWithLifecycle`) never reverts mid-sentence typing or IME
 * composition on a lagging recomposition, while genuine external insertions (dictation, slash or
 * `@mention` picks, starter prompts, quote/edit, or send clears) always place the cursor at the end.
 */
internal class ComposerTextFieldSync(initialText: String) {
    private var lastExternalText: String = initialText
    private val pendingLocalTexts = ArrayDeque<String>()

    /** Records a local text change emitted to `onTextChange` so its async echo is recognized. */
    fun recordLocalEdit(newText: String) {
        if (pendingLocalTexts.size >= MAX_PENDING_LOCAL_EDITS) {
            pendingLocalTexts.removeFirst()
        }
        pendingLocalTexts.addLast(newText)
    }

    /**
     * Pure read-only reconciliation for composition: returns the [TextFieldValue] the field should
     * display on this frame without mutating sync state (safe if composition restarts).
     */
    fun preview(current: TextFieldValue, externalText: String): TextFieldValue {
        if (externalText == lastExternalText) {
            return current
        }
        if (pendingLocalTexts.contains(externalText) || current.text == externalText) {
            return current
        }
        return TextFieldValue(
            text = externalText,
            selection = TextRange(externalText.length),
        )
    }

    /**
     * Commits an observed [externalText] once composition succeeds (called from `SideEffect`),
     * pruning matched in-flight local edits or resetting state on genuine external updates.
     */
    fun commitExternal(current: TextFieldValue, externalText: String): TextFieldValue {
        if (externalText == lastExternalText) {
            return current
        }
        lastExternalText = externalText
        val matchIndex = pendingLocalTexts.indexOf(externalText)
        if (matchIndex >= 0) {
            repeat(matchIndex + 1) { pendingLocalTexts.removeFirst() }
            return current
        }
        if (current.text == externalText) {
            pendingLocalTexts.clear()
            return current
        }
        pendingLocalTexts.clear()
        return TextFieldValue(
            text = externalText,
            selection = TextRange(externalText.length),
        )
    }

    private companion object {
        const val MAX_PENDING_LOCAL_EDITS = 32
    }
}

/** Non-focusable popup properties so the attach menu keeps focus on the text field and IME open. */
internal val AttachMenuPopupProperties = PopupProperties(
    focusable = false,
    dismissOnBackPress = false,
    dismissOnClickOutside = false,
)

/**
 * Shared state for the composer's `+` attach menu. Uses `Initial` (top-down) and `Main`
 * (bottom-up) pointer passes so taps inside the text field or `+` button keep the menu open,
 * while any other tap in the host screen closes it without interfering with IME window touches.
 */
class AttachMenuState {
    var open by mutableStateOf(false)
    private var keepOpen = false

    fun toggle() { open = !open }
    fun close() { open = false }

    /** Marks pointer downs inside this node so [dismissOnOutsideTap] keeps the menu open. */
    fun keepOpenOnTap(): Modifier = Modifier.pointerInput(this) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                if (event.changes.any { it.changedToDownIgnoreConsumed() }) keepOpen = true
            }
        }
    }

    /** Closes the menu on any pointer down in the host tree outside [keepOpenOnTap] nodes. */
    fun dismissOnOutsideTap(): Modifier = Modifier.pointerInput(this) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.any { it.changedToDownIgnoreConsumed() }) {
                    keepOpen = false
                    awaitPointerEvent(PointerEventPass.Main)
                    if (open && !keepOpen) open = false
                }
            }
        }
    }
}

/**
 * Full-width frosted/opaque floating composer capsule:
 * integrates `+` attach menu, `ModelChip`, `ContextRing`, `Mic` (dictation),
 * `OpenInFull` full-screen editor dialog, frosted quote/attachment chips, and rounded Send/Stop/Busy-mode
 * controls, with the round one-tap [VoiceButton] beside the resting capsule.
 */
@Composable
fun Composer(
    text: String,
    placeholder: String,
    replyReference: ComposerReplyReference?,
    action: ComposerAction,
    isSlashCommand: Boolean = false,
    attachments: List<Attachment> = emptyList(),
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onSubmitMode: (BusyInputMode) -> Unit,
    onPickChoice: (ComposerSendChoice) -> Unit = {},
    onRemoveReply: () -> Unit,
    onAttachmentAdded: (Attachment) -> Unit = {},
    onAttachmentRemoved: (String) -> Unit = {},
    onAttachmentFailed: (String) -> Unit = {},
    onOpenAttachment: (Attachment) -> Unit = {},
    /** How full this chat's context window is, shown in the composer's ring. */
    contextPercent: Double = 0.0,
    /** Tapping the ring opens the Context sheet; null hides it. */
    onOpenContext: (() -> Unit)? = null,
    /** Tapping the resting [VoiceButton] opens the live voice conversation in this chat. */
    onVoice: () -> Unit = { comingSoon() },
    /** A call has the microphone: no dictation, and the [VoiceButton] goes back to it. */
    callRunning: Boolean = false,
    modifier: Modifier = Modifier,
    /** Active model name shown in the expanded composer's ModelChip when available. */
    modelName: String? = null,
    /** Tapping the ModelChip opens the model & reasoning picker; null disables the chip. */
    onOpenModelPicker: (() -> Unit)? = null,
    /** Pending screenshot waiting for this chat's next turn (Ask Hermes About Screen). */
    pendingScreenshot: Attachment? = null,
    /** Discards [pendingScreenshot] and deletes its staged file. */
    onRemovePendingScreenshot: (() -> Unit)? = null,
    /** Non-null when the chat has messages or a running turn: moves [pendingScreenshot] to a new chat. */
    onMoveScreenshotToNewChat: (() -> Unit)? = null,
    /** Incremented to request keyboard focus on the composer field. */
    focusRequestNonce: Int = 0,
    /** Shared state for the `+` attach popup menu and its host-level outside-tap dismissal. */
    attachMenu: AttachMenuState = remember { AttachMenuState() },
) {
    var focused by remember { mutableStateOf(false) }
    var fullEditorOpen by remember { mutableStateOf(false) }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused) { if (!windowFocused) attachMenu.close() }
    if (attachMenu.open) {
        BackHandler(onBack = attachMenu::close)
    }
    fun closeAnd(action: () -> Unit): () -> Unit = { attachMenu.close(); action() }
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(focusRequestNonce) {
        if (focusRequestNonce > 0) {
            runCatching { focusRequester.requestFocus() }
            keyboardController?.show()
        }
    }
    val context = LocalContext.current
    val view = LocalView.current
    val hasCamera = remember(context) { context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }
    val device by ChatDeviceSettings.values.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val stagePaste: (String) -> Unit = { pasted ->
        scope.launch {
            val result = withContext(Dispatchers.IO) { AttachmentStaging.stageText(context, pasted) }
            when (result) {
                is StageResult.Staged -> onAttachmentAdded(result.attachment)
                is StageResult.TooLarge -> onAttachmentFailed(result.message)
                is StageResult.Failed -> onAttachmentFailed(result.message)
            }
        }
    }
    val dictation = rememberComposerDictation(
        text = text,
        onTextChange = onTextChange,
        onError = onAttachmentFailed,
    )
    val dictationHoldsSlot = ComposerDictation.holdsSendSlot(dictation.service.isDictating, dictation.service.isStarting)
    val hasAnyAttachments = attachments.isNotEmpty() || pendingScreenshot != null
    val rests = ComposerLayoutPolicy.rests(
        isDictating = dictationHoldsSlot || dictation.service.isTranscribing,
        hasText = text.isNotBlank() || hasAnyAttachments,
        hasFocus = focused,
        hasReply = replyReference != null,
        action = action,
        hasAttachments = hasAnyAttachments,
    )
    val showExpandEditorIcon = text.length >= 180 || text.count { it == '\n' } >= 3

    val pickers = rememberAttachmentPickers(
        onAttachmentAdded = onAttachmentAdded,
        onAttachmentFailed = onAttachmentFailed,
    )
    val reduceMotion = rememberReduceMotion()
    val horizontalPad by animateDpAsState(
        targetValue = if (rests) 16.dp else 12.dp,
        animationSpec = ConduitMotion.responseSpec(reduceMotion),
        label = "composerHorizontalPadding",
    )
    val composerShape = RoundedCornerShape(ConduitRadius.Composer)
    val textSync = remember { ComposerTextFieldSync(text) }
    var textFieldValue by remember {
        mutableStateOf(TextFieldValue(text = text, selection = TextRange(text.length)))
    }
    val syncedTextFieldValue = textSync.preview(textFieldValue, text)
    SideEffect {
        val committed = textSync.commitExternal(textFieldValue, text)
        if (committed !== textFieldValue) {
            textFieldValue = committed
        }
    }

    // Keep one fixed BasicTextField slot in the tree so focus never drops on resting/expanded morph.
    val field: @Composable (Modifier) -> Unit = { fieldModifier ->
        BasicTextField(
            value = syncedTextFieldValue,
            onValueChange = { next ->
                val previousText = textFieldValue.text
                if (next.text == previousText) {
                    textFieldValue = next
                } else {
                    dictation.service.yieldToTyping()
                    val inserted = PastedText.inserted(previousText, next.text)
                    if (inserted != null && PastedText.becomesAttachment(inserted)) {
                        stagePaste(inserted)
                    } else {
                        textSync.recordLocalEdit(next.text)
                        textFieldValue = next
                        onTextChange(next.text)
                    }
                }
            },
            modifier = attachMenu.keepOpenOnTap()
                .then(fieldModifier)
                .focusRequester(focusRequester)
                .onFocusChanged { focused = it.isFocused }
                .noAutofill(),
            textStyle = TextStyle(
                color = ConduitColors.TextPrimary,
                fontSize = 16.sp,
                lineHeight = 22.sp,
            ),
            cursorBrush = SolidColor(ConduitColors.Accent),
            keyboardOptions = KeyboardOptions(
                capitalization = if (device.autocorrect) {
                    KeyboardCapitalization.Sentences
                } else {
                    KeyboardCapitalization.None
                },
                autoCorrectEnabled = device.autocorrect,
                imeAction = if (device.returnKeySends) ImeAction.Send else ImeAction.Default,
            ),
            keyboardActions = KeyboardActions(onSend = { attachMenu.close(); onSend() }),
            maxLines = 6,
            decorationBox = { inner ->
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(end = 6.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (text.isEmpty()) {
                        Text(
                            text = tr(placeholder),
                            color = ConduitColors.TextTertiary,
                            fontSize = 16.sp,
                            lineHeight = 22.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    inner()
                }
            },
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            .padding(horizontal = horizontalPad)
            .padding(top = 6.dp, bottom = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ComposerLayoutPolicy.CONTROL_SPACING),
        ) {
            Box(modifier = Modifier.weight(1f)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(composerShape)
                        .background(ConduitColors.ComposerSurface, composerShape)
                        .border(1.dp, ConduitColors.ComposerStroke, composerShape)
                        .animateContentSize(animationSpec = ConduitMotion.responseSpec(reduceMotion)),
                ) {
                    // Stable chip container slot above the field so focus is preserved when chips change.
                    Column {
                        if (replyReference != null) {
                            ReplyReferenceChip(
                                reference = replyReference,
                                onRemove = onRemoveReply,
                                modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 10.dp),
                            )
                        }
                        if (hasAnyAttachments) {
                            AttachmentStrip(
                                attachments = attachments,
                                onRemove = onAttachmentRemoved,
                                onOpen = onOpenAttachment,
                                pendingScreenshot = pendingScreenshot,
                                onRemovePendingScreenshot = onRemovePendingScreenshot,
                                onMoveScreenshotToNewChat = onMoveScreenshotToNewChat,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (rests) Modifier.padding(horizontal = 6.dp, vertical = 6.dp) else Modifier),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box {
                            if (rests) {
                                AttachButton(attachMenu)
                            }
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            ImagePasteField(onImages = pickers.stage, onProblem = onAttachmentFailed) { pasteModifier ->
                                field(
                                    pasteModifier
                                        .fillMaxWidth()
                                        .then(
                                            if (rests) {
                                                Modifier.padding(vertical = 8.dp, horizontal = 2.dp)
                                            } else {
                                                Modifier.padding(
                                                    start = 18.dp,
                                                    end = if (showExpandEditorIcon) 48.dp else 18.dp,
                                                    top = 14.dp,
                                                    bottom = 6.dp,
                                                )
                                            },
                                        ),
                                )
                            }
                            if (!rests && showExpandEditorIcon) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(top = 4.dp, end = 4.dp)
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .clickable(role = Role.Button) {
                                            Haptics.tap(view)
                                            attachMenu.close()
                                            fullEditorOpen = true
                                        }
                                        .semantics { contentDescription = tr("Expand full-screen editor") },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.OpenInFull,
                                        contentDescription = null,
                                        tint = ConduitColors.TextSecondary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                        Box {
                            if (rests) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    ComposerMicButton(
                                        onClick = {
                                            Haptics.tap(view)
                                            attachMenu.close()
                                            dictation.onMicTap()
                                        },
                                        enabled = !callRunning,
                                    )
                                    if (onOpenContext != null) {
                                        ComposerContextRing(
                                            percent = contextPercent,
                                            onClick = closeAnd(onOpenContext),
                                        )
                                    }
                                    if (action == ComposerAction.Stop) {
                                        ComposerActionButton(
                                            action = action,
                                            isSlashCommand = isSlashCommand,
                                            onTap = closeAnd(onStop),
                                            onPickChoice = { attachMenu.close(); onPickChoice(it) },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (!rests) {
                        ClampedFontScale(maxFontScale = 1.25f) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 6.dp, end = 6.dp, top = 2.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AttachButton(attachMenu)

                                // Single weighted slot absorbs all free width between "+" and the trailing
                                // actions so ContextRing, Mic, and Send stay flush-right on wide screens
                                // while long model names ellipsize cleanly without pushing actions off.
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(horizontal = 4.dp),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    if (!modelName.isNullOrBlank()) {
                                        ModelChip(
                                            modelName = modelName,
                                            onClick = { attachMenu.close(); onOpenModelPicker?.invoke() },
                                            enabled = onOpenModelPicker != null,
                                        )
                                    }
                                }

                                if (onOpenContext != null) {
                                    ComposerContextRing(
                                        percent = contextPercent,
                                        onClick = closeAnd(onOpenContext),
                                    )
                                }

                                if (!dictationHoldsSlot) {
                                    ComposerMicButton(
                                        onClick = {
                                            Haptics.tap(view)
                                            attachMenu.close()
                                            dictation.onMicTap()
                                        },
                                        enabled = !callRunning,
                                    )
                                }

                                if (dictationHoldsSlot) {
                                    Spacer(Modifier.width(4.dp))
                                    DictationStopButton(service = dictation.service)
                                } else {
                                    ComposerActionButton(
                                        action = action,
                                        isSlashCommand = isSlashCommand,
                                        onTap = {
                                            attachMenu.close()
                                            when (action) {
                                                ComposerAction.Send -> {
                                                    Haptics.tap(view)
                                                    onSend()
                                                }
                                                ComposerAction.Stop -> onStop()
                                                ComposerAction.Steer -> onSubmitMode(BusyInputMode.Steer)
                                                ComposerAction.Interrupt -> onSubmitMode(BusyInputMode.Interrupt)
                                                ComposerAction.Queue -> onSubmitMode(BusyInputMode.Queue)
                                                ComposerAction.Unavailable -> Unit
                                            }
                                        },
                                        onPickChoice = { attachMenu.close(); onPickChoice(it) },
                                    )
                                }
                            }
                        }
                    }
                }
                // Anchor once to the composer capsule so the menu floats above typed text and stays
                // mounted across resting <-> expanded morphs.
                ConduitDropdownMenu(
                    expanded = attachMenu.open,
                    onDismissRequest = attachMenu::close,
                    offset = DpOffset(0.dp, (-8).dp),
                    properties = AttachMenuPopupProperties,
                ) {
                    DropdownMenuItem(
                        text = { Text(tr("Photo library")) },
                        leadingIcon = { Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        onClick = { attachMenu.close(); pickers.pickPhotos() },
                    )
                    if (hasCamera) {
                        DropdownMenuItem(
                            text = { Text(tr("Camera")) },
                            leadingIcon = { Icon(Icons.Rounded.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            onClick = { attachMenu.close(); pickers.takePhoto() },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(tr("Document or file")) },
                        leadingIcon = { Icon(Icons.Rounded.AttachFile, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        onClick = { attachMenu.close(); pickers.pickDocument() },
                    )
                }
            }
            if (rests) {
                VoiceButton(
                    onClick = {
                        Haptics.tap(view)
                        attachMenu.close()
                        onVoice()
                    },
                    label = if (callRunning) tr("Return to call") else tr("Voice"),
                )
            }
        }
    }

    if (fullEditorOpen) {
        FullScreenComposerDialog(
            text = text,
            canSend = text.isNotBlank() || hasAnyAttachments,
            onTextChange = onTextChange,
            onSend = {
                fullEditorOpen = false
                onSend()
            },
            onDismiss = { fullEditorOpen = false },
        )
    }
}

private class AttachmentPickers(
    val pickPhotos: () -> Unit,
    val takePhoto: () -> Unit,
    val pickDocument: () -> Unit,
    /** Stages files already in hand (a paste), then calls back, also when the screen closes first. */
    val stage: (List<Uri>, () -> Unit) -> Unit,
)

@Composable
private fun rememberAttachmentPickers(
    onAttachmentAdded: (Attachment) -> Unit,
    onAttachmentFailed: (String) -> Unit,
): AttachmentPickers {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var cameraOutput by remember { mutableStateOf<File?>(null) }
    val attachmentLimit = ChatDeviceSettings.attachmentLimitMegabytes()

    fun report(result: StageResult) {
        when (result) {
            is StageResult.Staged -> {
                DiagLog.record("attach", "Staged ${attachmentSizeClass(result.attachment.byteCount)}")
                onAttachmentAdded(result.attachment)
            }
            is StageResult.TooLarge -> {
                DiagLog.record("attach", "TooLarge >=8MB")
                onAttachmentFailed(result.message)
            }
            is StageResult.Failed -> {
                DiagLog.record("attach", "Failed unknown")
                onAttachmentFailed(result.message)
            }
        }
    }

    fun stage(uris: List<Uri>, onRead: () -> Unit = {}) {
        scope.launch {
            val results = withContext(Dispatchers.IO) {
                uris.map { uri -> AttachmentStaging.stage(context, uri, attachmentLimit) }
            }
            // Failures last, because a file that joins the draft clears the error line.
            results.sortedBy { it !is StageResult.Staged }.forEach(::report)
        }.invokeOnCompletion { onRead() }
    }

    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(10),
    ) { uris -> stage(uris) }
    val documentPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) stage(listOf(uri)) }
    val camera = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { saved ->
        val file = cameraOutput
        cameraOutput = null
        if (saved && file != null) {
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    AttachmentStaging.stageCameraShot(context, file, attachmentLimit)
                }
                report(result)
            }
        } else {
            file?.delete()
        }
    }

    // ACTION_IMAGE_CAPTURE throws SecurityException when the manifest declares
    // CAMERA without the caller holding it, and ActivityNotFoundException when no
    // camera app handles the intent. SecurityException invokes onDenied (first try
    // asks for CAMERA and retries once; a second denial is terminal);
    // ActivityNotFoundException fails immediately without requesting CAMERA.
    fun startCamera(onDenied: () -> Unit) {
        val file = AttachmentStaging.cameraFile(context)
        val uri = AttachmentStaging.contentUri(context, file)
        AttachmentStaging.grantCameraWrite(context, uri)
        cameraOutput = file
        try {
            camera.launch(uri)
        } catch (_: SecurityException) {
            cameraOutput = null
            file.delete()
            onDenied()
        } catch (_: ActivityNotFoundException) {
            cameraOutput = null
            file.delete()
            onAttachmentFailed(tr("No camera app is available."))
        }
    }

    // Keep cameraPermission below camera so camera is registered first
    // if the activity recreates while the permission dialog is open.
    val cameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val reportDenied = {
            onAttachmentFailed(tr("Taking a photo or video needs camera access. You can allow it in Settings."))
        }
        if (granted) startCamera(onDenied = reportDenied) else reportDenied()
    }

    return AttachmentPickers(
        pickPhotos = {
            photoPicker.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo),
            )
        },
        takePhoto = { startCamera(onDenied = { cameraPermission.launch(Manifest.permission.CAMERA) }) },
        pickDocument = { documentPicker.launch(arrayOf("*/*")) },
        stage = ::stage,
    )
}

@Composable
private fun AttachmentStrip(
    attachments: List<Attachment>,
    onRemove: (String) -> Unit,
    onOpen: (Attachment) -> Unit,
    pendingScreenshot: Attachment? = null,
    onRemovePendingScreenshot: (() -> Unit)? = null,
    onMoveScreenshotToNewChat: (() -> Unit)? = null,
) {
    Box(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(ConduitRadius.Composer))) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (pendingScreenshot != null) {
                ComposerAttachmentChip(
                    attachment = pendingScreenshot,
                    onRemove = { onRemovePendingScreenshot?.invoke() },
                    onOpen = { onOpen(pendingScreenshot) },
                )
                if (onMoveScreenshotToNewChat != null) {
                    ScreenshotNewChatButton(onClick = onMoveScreenshotToNewChat)
                }
            }
            attachments.forEach { attachment ->
                ComposerAttachmentChip(
                    attachment = attachment,
                    onRemove = { onRemove(attachment.id) },
                    onOpen = { onOpen(attachment) },
                )
            }
        }
    }
}

/**
 * One staged attachment chip for the composer attachment strip:
 * `14.dp` radius, `accent@9%` fill, `1.dp cardStroke`, `36.dp` thumbnail/icon tile, title + detail,
 * and `Icons.Rounded.Close`.
 */
@Composable
fun ComposerAttachmentChip(
    attachment: Attachment,
    onRemove: () -> Unit,
    onOpen: () -> Unit,
) {
    val chipShape = RoundedCornerShape(ConduitRadius.AttachmentChip)
    val isPasted = attachment.preview != null
    Row(
        modifier = Modifier
            .clip(chipShape)
            .background(ConduitColors.Accent.copy(alpha = 0.09f), chipShape)
            .border(1.dp, ConduitColors.CardStroke, chipShape)
            .padding(start = 6.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.clickable(role = Role.Button, onClick = onOpen),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(ConduitColors.Accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    isPasted -> Icon(
                        imageVector = Icons.Rounded.ContentPaste,
                        contentDescription = null,
                        tint = ConduitColors.Accent,
                        modifier = Modifier.size(18.dp),
                    )
                    attachment.kind == AttachmentKind.Image -> AsyncImage(
                        model = attachment.uri,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(36.dp),
                    )
                    attachment.kind == AttachmentKind.Video -> Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = ConduitColors.Accent,
                        modifier = Modifier.size(18.dp),
                    )
                    else -> Icon(
                        imageVector = Icons.Rounded.Description,
                        contentDescription = null,
                        tint = ConduitColors.Accent,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.widthIn(max = 152.dp)) {
                Text(
                    text = AttachmentTypePolicy.displayName(attachment),
                    color = ConduitColors.TextPrimary,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = AttachmentTypePolicy.detailLabel(attachment),
                    color = ConduitColors.TextSecondary,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = trf("Remove %s", AttachmentTypePolicy.displayName(attachment)),
                tint = ConduitColors.TextSecondary,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

@Composable
private fun AttachButton(attachMenu: AttachMenuState) {
    val view = LocalView.current
    val reduceMotion = rememberReduceMotion()
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(44.dp)
            .then(attachMenu.keepOpenOnTap())
            .conduitPressable(interactionSource = interactionSource, reduceMotion = reduceMotion)
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = ConduitColors.Accent.copy(alpha = 0.16f)),
                role = Role.Button,
                onClick = {
                    Haptics.tap(view)
                    attachMenu.toggle()
                },
            )
            .semantics { contentDescription = tr("Add attachment") },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(ConduitColors.Accent.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = null,
                tint = ConduitColors.Accent,
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

@Composable
private fun ModelChip(
    modelName: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val view = LocalView.current
    val reduceMotion = rememberReduceMotion()
    val interaction = remember { MutableInteractionSource() }
    val shortName = remember(modelName) { modelName.substringAfterLast('/') }
    val shape = RoundedCornerShape(50)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = modifier
            .conduitPressable(interactionSource = interaction, enabled = enabled, reduceMotion = reduceMotion)
            .defaultMinSize(minHeight = 32.dp)
            .clip(shape)
            .background(ConduitColors.CardFill, shape)
            .border(0.5.dp, ConduitColors.CardStroke, shape)
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = true, color = ConduitColors.TextPrimary.copy(alpha = 0.12f)),
                enabled = enabled,
                role = Role.Button,
                onClick = {
                    Haptics.tap(view)
                    onClick()
                },
            )
            .semantics { contentDescription = trf("Model: %s", shortName) }
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.AutoAwesome,
            contentDescription = null,
            tint = ConduitColors.Accent,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = shortName,
            style = MaterialTheme.typography.labelMedium,
            color = ConduitColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ComposerMicButton(
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val reduceMotion = rememberReduceMotion()
    val interaction = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .size(44.dp)
            .conduitPressable(interactionSource = interaction, reduceMotion = reduceMotion)
            .clip(CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = true, color = ConduitColors.TextPrimary.copy(alpha = 0.12f)),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .alpha(if (enabled) 1f else 0.4f)
            .semantics { contentDescription = tr("Dictate") },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(ConduitColors.CardFill),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Mic,
                contentDescription = null,
                tint = ConduitColors.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/**
 * `44.dp` touch target wrapping a `32.dp` context arc ring
 * (`accent` normal, `attention` >= 80%, `error` >= 95%, `9.sp` bold tabular percent).
 */
@Composable
private fun ComposerContextRing(
    percent: Double,
    onClick: () -> Unit,
) {
    val view = LocalView.current
    val reduceMotion = rememberReduceMotion()
    val interaction = remember { MutableInteractionSource() }
    val clamped = percent.coerceIn(0.0, 100.0)
    val fraction = (clamped / 100.0).toFloat()
    val rounded = clamped.roundToInt()
    val arcColor = when {
        rounded >= 95 -> ConduitColors.Error
        rounded >= 80 -> ConduitColors.Attention
        else -> ConduitColors.Accent
    }
    val trackColor = ConduitColors.overlay(0.18f)

    Box(
        modifier = Modifier
            .size(44.dp)
            .conduitPressable(interactionSource = interaction, reduceMotion = reduceMotion)
            .clip(CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = true, color = ConduitColors.TextPrimary.copy(alpha = 0.12f)),
                role = Role.Button,
                onClick = {
                    Haptics.tap(view)
                    onClick()
                },
            )
            .semantics { contentDescription = trf("Context usage, %s percent", rounded) },
        contentAlignment = Alignment.Center,
    ) {
        Box(modifier = Modifier.size(32.dp), contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.size(32.dp)) {
                val stroke = 3.dp.toPx()
                val radius = (size.minDimension - stroke) / 2f
                drawCircle(
                    color = trackColor,
                    radius = radius,
                    style = Stroke(width = stroke),
                )
                if (fraction > 0f) {
                    drawArc(
                        color = arcColor,
                        startAngle = -90f,
                        sweepAngle = fraction * 360f,
                        useCenter = false,
                        topLeft = Offset(stroke / 2f, stroke / 2f),
                        size = Size(size.width - stroke, size.height - stroke),
                        style = Stroke(width = stroke, cap = StrokeCap.Round),
                    )
                }
            }
            Text(
                text = "$rounded%",
                style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                color = ConduitColors.TextPrimary,
                maxLines = 1,
            )
        }
    }
}

/** Trailing Send / Stop / Busy-mode action button (`44.dp` hit / `32.dp` circle) with long-press mode menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ComposerActionButton(
    action: ComposerAction,
    isSlashCommand: Boolean,
    onTap: () -> Unit,
    onPickChoice: (ComposerSendChoice) -> Unit,
) {
    val choices = composerSendChoices(action, isSlashCommand)
    var menuOpen by remember(action) { mutableStateOf(false) }
    val reduceMotion = rememberReduceMotion()
    val interactionSource = remember { MutableInteractionSource() }
    val enabled = action != ComposerAction.Unavailable

    val fill: Color
    val iconColor: Color
    val icon: ImageVector
    val label: String

    when (action) {
        ComposerAction.Stop -> {
            fill = ConduitColors.Error
            iconColor = Color.White
            icon = Icons.Rounded.Stop
            label = tr("Stop")
        }
        ComposerAction.Steer -> {
            fill = ConduitColors.Aura
            iconColor = Color.White
            icon = Icons.AutoMirrored.Rounded.CallSplit
            label = BusyInputMode.Steer.title
        }
        ComposerAction.Interrupt -> {
            fill = ConduitColors.Attention
            iconColor = Color.White
            icon = Icons.Rounded.FlashOn
            label = BusyInputMode.Interrupt.title
        }
        ComposerAction.Queue -> {
            fill = ConduitColors.Aura
            iconColor = Color.White
            icon = Icons.Rounded.Schedule
            label = BusyInputMode.Queue.title
        }
        ComposerAction.Send -> {
            fill = ConduitColors.Accent
            iconColor = ConduitColors.OnAccent
            icon = Icons.Rounded.ArrowUpward
            label = tr("Send")
        }
        ComposerAction.Unavailable -> {
            fill = ConduitColors.TextPrimary.copy(alpha = 0.14f)
            iconColor = ConduitColors.TextTertiary
            icon = Icons.Rounded.ArrowUpward
            label = tr("Send")
        }
    }

    val activeBusyMode = when (action) {
        ComposerAction.Steer -> BusyInputMode.Steer
        ComposerAction.Interrupt -> BusyInputMode.Interrupt
        ComposerAction.Queue -> BusyInputMode.Queue
        else -> null
    }
    val modeChoices = choices.filterIsInstance<ComposerSendChoice.Mode>()
    val slashChoices = choices.filterNot { it is ComposerSendChoice.Mode }

    Box {
        Box(
            modifier = Modifier
                .size(44.dp)
                .conduitPressable(interactionSource = interactionSource, enabled = enabled, reduceMotion = reduceMotion)
                .clip(CircleShape)
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = ripple(bounded = true, color = iconColor.copy(alpha = 0.20f)),
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onTap,
                    onLongClick = { if (choices.isNotEmpty()) menuOpen = true },
                )
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(fill),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconColor,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        ConduitDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            modeChoices.forEach { choice ->
                val selected = choice.mode == activeBusyMode
                val choiceIcon = when (choice.mode) {
                    BusyInputMode.Steer -> Icons.AutoMirrored.Rounded.CallSplit
                    BusyInputMode.Interrupt -> Icons.Rounded.FlashOn
                    BusyInputMode.Queue -> Icons.Rounded.Schedule
                }
                DropdownMenuItem(
                    text = { Text(tr(choice.title)) },
                    leadingIcon = {
                        Icon(
                            imageVector = choiceIcon,
                            contentDescription = null,
                            tint = if (selected) ConduitColors.Accent else ConduitColors.TextSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    trailingIcon = if (selected) {
                        {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = ConduitColors.Accent,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    } else {
                        null
                    },
                    onClick = {
                        menuOpen = false
                        onPickChoice(choice)
                    },
                )
            }
            if (modeChoices.isNotEmpty() && slashChoices.isNotEmpty()) {
                HorizontalDivider(thickness = 0.5.dp, color = ConduitColors.Divider)
            }
            slashChoices.forEach { choice ->
                val choiceIcon = when (choice) {
                    ComposerSendChoice.Background -> Icons.Rounded.WorkHistory
                    ComposerSendChoice.Btw -> Icons.Rounded.ChatBubbleOutline
                    is ComposerSendChoice.Mode -> Icons.Rounded.Schedule
                }
                DropdownMenuItem(
                    text = { Text(tr(choice.title)) },
                    leadingIcon = {
                        Icon(
                            imageVector = choiceIcon,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    onClick = {
                        menuOpen = false
                        onPickChoice(choice)
                    },
                )
            }
        }
    }
}

/**
 * Frosted "Replying to…" chip above the composer field.
 */
@Composable
fun ReplyReferenceChip(
    reference: ComposerReplyReference,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(ConduitRadius.ReplyChip)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(ConduitColors.TextPrimary.copy(alpha = 0.05f), shape)
            .border(0.5.dp, ConduitColors.CardStroke, shape)
            .padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.FormatQuote,
            contentDescription = null,
            tint = ConduitColors.Accent,
            modifier = Modifier.size(18.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = trf("Replying to %s", reference.authorName),
                color = ConduitColors.TextPrimary,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = reference.excerpt.replace('\n', ' '),
                color = ConduitColors.TextSecondary,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = tr("Remove quoted reply"),
                tint = ConduitColors.TextSecondary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/**
 * The round 56 dp accent voice button beside the resting composer (iOS `V2VoiceButton`),
 * matching the tab bar's main action circle with five static waveform bars.
 */
@Composable
fun VoiceButton(onClick: () -> Unit, modifier: Modifier = Modifier, label: String = tr("Voice")) {
    val isDark = AppearanceSettings.isDark
    val reduceMotion = rememberReduceMotion()
    val interactionSource = remember { MutableInteractionSource() }
    val iconColor = ConduitColors.OnAccent
    val shadowColor = Color.Black.copy(alpha = if (isDark) 0.38f else 0.14f)

    Box(
        modifier = modifier
            .size(56.dp)
            .conduitPressable(interactionSource = interactionSource, reduceMotion = reduceMotion)
            .shadow(
                elevation = if (isDark) 8.dp else 6.dp,
                shape = CircleShape,
                ambientColor = shadowColor,
                spotColor = shadowColor,
            )
            .clip(CircleShape)
            .background(ConduitColors.Accent, CircleShape)
            .border(width = 1.dp, brush = ConduitColors.prominentBorderBrush(), shape = CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = iconColor.copy(alpha = 0.18f)),
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        V2VoiceBars(color = iconColor, animating = false)
    }
}

@Composable
private fun FullScreenComposerDialog(
    text: String,
    canSend: Boolean,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    onDismiss: () -> Unit,
) {
    val view = LocalView.current
    val editorSync = remember { ComposerTextFieldSync(text) }
    var editorValue by remember {
        mutableStateOf(TextFieldValue(text = text, selection = TextRange(text.length)))
    }
    val syncedEditorValue = editorSync.preview(editorValue, text)
    SideEffect {
        val committed = editorSync.commitExternal(editorValue, text)
        if (committed !== editorValue) {
            editorValue = committed
        }
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        ConduitBackdrop(drifts = false) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                ConduitSheetHeader(
                    title = tr("Message"),
                    subtitle = trf("%s characters", text.length),
                    onDismiss = onDismiss,
                )
                OutlinedTextField(
                    value = syncedEditorValue,
                    onValueChange = { next ->
                        val previousText = editorValue.text
                        if (next.text != previousText) {
                            editorSync.recordLocalEdit(next.text)
                        }
                        editorValue = next
                        if (next.text != previousText) {
                            onTextChange(next.text)
                        }
                    },
                    placeholder = { Text(tr("Write your message…")) },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(16.dp)
                        .noAutofill(),
                )
                HorizontalDivider(thickness = 0.5.dp, color = ConduitColors.Divider)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    ConduitAccentButton(
                        label = tr("Send"),
                        icon = Icons.Rounded.ArrowUpward,
                        style = AccentButtonStyle.PRIMARY,
                        enabled = canSend,
                        onClick = {
                            Haptics.tap(view)
                            onSend()
                        },
                    )
                }
            }
        }
    }
}
