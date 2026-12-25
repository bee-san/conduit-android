package app.conduit.android.ui

import app.conduit.android.data.tr
import app.conduit.android.data.trf
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.conduit.android.data.AnimatedPicture
import app.conduit.android.data.BotCapabilities
import app.conduit.android.data.BotCategories
import app.conduit.android.data.BotCreateRequest
import app.conduit.android.data.BotEditorDraft
import app.conduit.android.data.BotManagement
import app.conduit.android.data.BotProfileDetails
import app.conduit.android.data.BotProfileSlug
import app.conduit.android.data.BotSaveResult
import app.conduit.android.data.ProfileModelDefaults
import app.conduit.android.data.ReasoningLevel
import app.conduit.android.proto.BotProfile
import app.conduit.android.proto.StarterFace
import app.conduit.android.proto.StarterFaces
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.botFaceShape
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** What the bot editor opens on: a new bot, or an existing bot by its profile name (iOS `BotEditorSheet.Mode`). */
sealed interface BotEditorTarget {
    data object New : BotEditorTarget
    data class Edit(val name: String) : BotEditorTarget
}

/**
 * Seeds [draft] with [bot]'s roster metadata (`name`, `description`, `color`, `face`, `category`)
 * when editing an existing bot whose roster entry arrives asynchronously after first composition,
 * without overwriting fields already edited by the user or re-seeding after [seededBotName] matches.
 */
internal fun seedBotEditorDraftIfNeeded(
    draft: BotEditorDraft,
    bot: BotProfile?,
    seededBotName: String?,
): Pair<BotEditorDraft, String?> {
    if (bot == null || seededBotName == bot.name) return draft to seededBotName
    val seeded = draft.copy(
        name = draft.name.ifEmpty { bot.botTitle.orEmpty() },
        description = draft.description.ifEmpty { bot.profileDescription },
        color = draft.color ?: bot.appearanceColor,
        face = draft.face ?: (StarterFaces.storedFace(bot.botMeta) ?: bot.starterFace),
        category = draft.category ?: bot.category?.name,
    )
    return seeded to bot.name
}

/**
 * New Bot and Edit Bot (iOS `BotEditorSheet`, BotEditorSheet.swift): the
 * picture, its starter face, name, description, personality, then Advanced
 * (Start From, model, keys, bundled skills, and the Skills, Tools and MCP
 * choices). Create writes `profiles.create`, then the look and picture;
 * Save writes only what changed. Not built: Bring to Life pictures,
 * picture generation, Category, the plugin switch and the Folder row.
 *
 * [onClose] gets the sentence to show on Bots Home, if any (a save's warning).
 */
@Composable
fun BotEditorScreen(
    viewModel: BotsViewModel,
    connection: ConduitConnection,
    target: BotEditorTarget,
    onClose: (notice: String?) -> Unit,
    /** Opens the new bot's Bot Chat after a create: its stored id, in the bot's profile. */
    onOpenChat: (String, String?) -> Unit = { _, _ -> },
    /** True when the connected plugin advertises `bot-work-settings` (iOS `servesBotWorkSettings`). */
    servesBotWorkSettings: Boolean = false,
    /** Opens Edit Bot > Work for the edited bot. */
    onOpenWorkSettings: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val bot: BotProfile? = (target as? BotEditorTarget.Edit)?.let { edit ->
        state.roster.firstOrNull { it.name == edit.name }
            ?: state.roster.firstOrNull { it.name.equals(edit.name, ignoreCase = true) }
    }
    val isCreating = target is BotEditorTarget.New
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var seededBotName by rememberSaveable(target) { mutableStateOf(bot?.name) }
    var detailsSeeded by rememberSaveable(target) { mutableStateOf(false) }
    var capabilitiesCloneSource by rememberSaveable(target) { mutableStateOf<String?>(null) }
    var draft by rememberSaveable(target, stateSaver = jsonSaver()) {
        mutableStateOf(seedBotEditorDraftIfNeeded(BotEditorDraft(), bot, seededBotName = null).first)
    }
    var details by remember { mutableStateOf<BotProfileDetails?>(null) }
    var detailsFailed by remember { mutableStateOf(false) }
    var reloadDetails by remember { mutableStateOf(0) }
    var catalog by remember { mutableStateOf<ProfileModelDefaults?>(null) }
    var showsAdvanced by rememberSaveable(target) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmModel by remember { mutableStateOf<String?>(null) }
    var pickedPreview by remember { mutableStateOf<Bitmap?>(null) }
    // A picked GIF or video lands in the draft once it is made: no saving or other picture until then.
    var preparing by remember { mutableStateOf(false) }
    // New Category…'s name prompt (BotCategories).
    var namingCategory by rememberSaveable(target) { mutableStateOf(false) }
    var categoryName by rememberSaveable(target) { mutableStateOf("") }

    // Edit Bot: seed roster metadata if `bot` arrived asynchronously, then load full details
    // (description, SOUL, model pin, skills, tools, MCP).
    LaunchedEffect(bot?.name, reloadDetails) {
        if (bot == null) return@LaunchedEffect
        val (seededDraft, updatedSeeded) = seedBotEditorDraftIfNeeded(draft, bot, seededBotName)
        if (updatedSeeded != seededBotName) {
            draft = seededDraft
            seededBotName = updatedSeeded
        }
        detailsFailed = false
        val loaded = viewModel.describe(bot)
        if (loaded == null) {
            detailsFailed = true
        } else {
            details = loaded
            if (!detailsSeeded) {
                draft = draft.copy(
                    description = loaded.description.ifEmpty { draft.description },
                    soul = loaded.soul,
                    provider = loaded.provider,
                    model = loaded.model,
                    capabilities = loaded.capabilities,
                    capabilitiesBaseline = loaded.capabilities,
                )
                detailsSeeded = true
            }
        }
    }
    // New Bot: the Start From profile's skills, tools and MCP, staged until Create.
    LaunchedEffect(isCreating, draft.cloneFrom) {
        if (!isCreating) return@LaunchedEffect
        if (draft.cloneFrom.isBlank()) {
            capabilitiesCloneSource = ""
            draft = draft.copy(capabilities = null, capabilitiesBaseline = null)
            return@LaunchedEffect
        }
        if (capabilitiesCloneSource == draft.cloneFrom && draft.capabilities != null) return@LaunchedEffect
        val loaded = viewModel.capabilitiesOf(draft.cloneFrom)
        draft = draft.copy(capabilities = loaded, capabilitiesBaseline = loaded)
        capabilitiesCloneSource = draft.cloneFrom
    }
    // The model catalog for the Model pickers.
    LaunchedEffect(showsAdvanced) {
        if (showsAdvanced && catalog == null) {
            catalog = try { connection.modelDefaults() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        }
    }

    fun usePicture(png: ByteArray) {
        error = null
        draft = draft.copy(newAvatarPng = png, removesAvatar = false)
        pickedPreview = BitmapFactory.decodeByteArray(png, 0, png.size)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val png = withContext(Dispatchers.IO) { BotPictureNormalizer.png(context, uri) }
            if (png == null) error = tr("That picture could not be used.") else usePicture(png)
        }
    }
    val motionPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        preparing = true
        error = null
        scope.launch {
            val picked = MovingPicturePicker.pick(context, uri)
            preparing = false
            when (picked) {
                is PickedPicture.Ready -> usePicture(picked.png)
                PickedPicture.Unreadable -> error = tr("That picture could not be used.")
                PickedPicture.TooLarge -> error = tr("That animation is too large. Try a shorter or simpler clip.")
            }
        }
    }

    val identity = if (isCreating) BotProfileSlug.slug(draft.name).let { slug ->
        Triple(
            slug,
            BotProfileSlug.isValid(slug),
            (state.roster.map { it.name }).any { it.equals(slug, ignoreCase = true) },
        )
    } else null
    val canSave = !saving && !preparing && when {
        isCreating -> identity != null && identity.second && !identity.third
        else -> bot != null
    }

    fun finish(result: BotSaveResult, createdSlug: String?) {
        saving = false
        when (result) {
            is BotSaveResult.Saved -> {
                if (createdSlug != null && !result.needsModel) {
                    // A new bot's Bot Chat opens on its introduction (iOS `openNewBotChat`).
                    val created = viewModel.state.value.roster.firstOrNull { it.name == createdSlug }
                    if (created != null) viewModel.openChat(created, onOpenChat)
                }
                onClose(result.warning)
            }
            is BotSaveResult.ConfirmModel -> confirmModel = result.message
            is BotSaveResult.Failed -> error = result.message
        }
    }

    fun save() {
        saving = true
        error = null
        scope.launch {
            val result = if (bot == null) viewModel.create(draft) else viewModel.update(bot, draft, details)
            finish(result, if (bot == null) BotProfileSlug.slug(draft.name) else null)
        }
    }

    InfoPage(title = if (isCreating) tr("New Bot") else tr("Edit Bot"), onBack = { onClose(null) }) {
        error?.takeIf { it.isNotEmpty() }?.let { Text(it, color = ConduitColors.Attention, fontSize = 13.sp, lineHeight = 17.sp) }

        // --- Picture ---
        InfoSection(tr("Picture")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                EditorPortrait(
                    bot = bot,
                    draft = draft,
                    preview = pickedPreview,
                    stored = bot?.let { state.pictures[it.name] },
                    storedMoving = bot?.let { state.moving[it.name] },
                    preparing = preparing,
                )
                Spacer(Modifier.width(16.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        pictureStatus(bot, draft),
                        color = ConduitColors.TextSecondary,
                        fontSize = 13.sp,
                    )
                    PictureButton(tr("Choose Photo"), !preparing) { picker.launch("image/*") }
                    PictureButton(tr("Choose GIF or Video"), !preparing) {
                        motionPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                    }
                    if (draft.newAvatarPng != null) {
                        PictureButton(tr("Keep Photo"), !preparing) {
                            draft = draft.copy(newAvatarPng = null)
                            pickedPreview = null
                        }
                    } else if (bot?.hasAvatar == true && !draft.removesAvatar) {
                        PictureButton(tr("Remove Photo"), !preparing, ConduitColors.Attention) { draft = draft.copy(removesAvatar = true) }
                    } else if (draft.removesAvatar) {
                        PictureButton(tr("Keep Photo"), !preparing) { draft = draft.copy(removesAvatar = false) }
                    }
                }
            }
        }

        // --- Face ---
        InfoSection(tr("Face")) {
            val faces = StarterFaces.set
            faces.indices.chunked(6).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    row.forEach { index ->
                        val selected = (draft.face ?: bot?.starterFace ?: 0) == index
                        FaceButton(faces[index], selected) {
                            // The face's color is the bot's color until a picture is picked.
                            draft = draft.copy(face = index, color = faces[index].hex)
                        }
                    }
                }
            }
            Footnote(tr("Shown until the bot has a picture. Its color is the bot's color in Conduit."))
        }

        // --- Name ---
        if (isCreating) {
            InfoSection(tr("Name")) {
                OutlinedTextField(
                    value = draft.name,
                    onValueChange = { draft = draft.copy(name = it); error = null },
                    placeholder = { Text(tr("Name")) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    colors = sheetFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
                when {
                    identity == null || draft.name.isBlank() ->
                        Footnote(tr("The bot gets its own Hermes profile, chat, memory and skills."))
                    !identity.second -> Text(tr("Use at least one letter or number."), color = ConduitColors.Attention, fontSize = 13.sp)
                    identity.third -> Text(trf("A profile named %s already exists.", identity.first), color = ConduitColors.Attention, fontSize = 13.sp)
                    else -> Footnote(trf("Profile ID: %s", identity.first))
                }
            }
        } else if (bot != null) {
            InfoSection(tr("Display Name")) {
                OutlinedTextField(
                    value = draft.name,
                    onValueChange = { draft = draft.copy(name = it); error = null },
                    placeholder = { Text(bot.displayName.ifEmpty { bot.name }) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    colors = sheetFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Footnote(trf("Profile ID: %s", bot.name))
            }
        }

        // --- Description ---
        InfoSection(tr("Description")) {
            OutlinedTextField(
                value = draft.description,
                onValueChange = { draft = draft.copy(description = it) },
                placeholder = { Text(tr("What this bot is for")) },
                minLines = 2,
                maxLines = 5,
                colors = sheetFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // --- Category: the heading Bots Home files the bot under (iOS `categorySection`) ---
        InfoSection(tr("Category")) {
            val newChoice = "\u0001new"
            val names = BotCategories.names(state.roster).let { shown ->
                val current = draft.category
                if (current != null && shown.none { BotCategories.same(it, current) }) shown + current else shown
            }
            val value = names.firstOrNull { BotCategories.same(it, draft.category) } ?: ""
            MenuRow(
                label = tr("Category"),
                value = value.ifEmpty { tr("None") },
                choices = listOf("" to tr("None")) + names.map { it to it } + listOf(newChoice to tr("New Category…")),
                onPick = { picked ->
                    if (picked == newChoice) {
                        categoryName = ""
                        namingCategory = true
                    } else {
                        draft = draft.copy(category = picked.ifEmpty { null })
                    }
                },
            )
            Footnote(tr("Bots Home shows the bot under this heading."))
        }

        // --- Personality (SOUL) ---
        InfoSection(tr("Personality")) {
            when {
                isCreating || details != null -> {
                    OutlinedTextField(
                        value = draft.soul,
                        onValueChange = { draft = draft.copy(soul = it) },
                        placeholder = { Text(tr("Not set")) },
                        minLines = 3,
                        maxLines = 10,
                        colors = sheetFieldColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Footnote(
                        if (isCreating) {
                            tr("Optional. Leave empty to start from a short identity built from the name and description.")
                        } else {
                            tr("Saved as the bot's SOUL.md.")
                        },
                    )
                }
                detailsFailed -> {
                    Text(tr("Could not load this bot's personality."), color = ConduitColors.Attention, fontSize = 13.sp)
                    ActionButton(tr("Try Again"), ConduitColors.Accent) { reloadDetails += 1 }
                }
                else -> CircularProgressIndicator(color = ConduitColors.Accent, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
            }
        }

        // --- Work (iOS `workSection`, BotEditorSheet.swift:724) ---
        // No section header over it: its one row is Work, only for an existing bot on a plugin that serves it.
        if (bot != null && servesBotWorkSettings) {
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = !saving, role = Role.Button, onClick = onOpenWorkSettings)
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = tr("Work (workstreams)", fallback = "Work"),
                            color = ConduitColors.TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = ConduitColors.TextTertiary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Footnote(
                        trf(
                            "How %s hands tasks to workstreams and keeps track of them in its Bot Chat.",
                            bot.displayLabel,
                        ),
                    )
                }
            }
        }

        // --- Advanced ---
        InfoSection(tr("Advanced")) {
            Row(
                Modifier.fillMaxWidth().clickable { showsAdvanced = !showsAdvanced }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("Advanced"), color = ConduitColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.weight(1f))
                Text(if (showsAdvanced) tr("Shown") else tr("Hidden"), color = ConduitColors.TextSecondary, fontSize = 14.sp)
            }
            if (showsAdvanced) {
                if (isCreating) {
                    val others = state.roster.filter { !BotManagement.isDefaultProfile(it.name) }
                    MenuRow(
                        label = tr("Start From"),
                        value = startFromTitle(draft.cloneFrom, state.roster),
                        choices = listOf(BotCreateRequest.MAIN_PROFILE to tr("Main Profile")) +
                            others.map { it.name to it.displayLabel } +
                            listOf("" to tr("Fresh Profile")),
                        onPick = { draft = draft.copy(cloneFrom = it) },
                    )
                }
                val providers = catalog?.providers.orEmpty()
                if (providers.isNotEmpty()) {
                    val provider = providers.firstOrNull { it.name == draft.provider || it.matches(draft.provider) }
                    MenuRow(
                        label = tr("Provider"),
                        value = provider?.title ?: draft.provider.ifEmpty { if (isCreating) tr("Same as Start From") else tr("Not set") },
                        choices = (if (isCreating) listOf("" to tr("Same as Start From")) else emptyList()) +
                            providers.map { it.name to it.title },
                        onPick = { picked ->
                            val first = providers.firstOrNull { it.name == picked }?.models?.firstOrNull()?.id.orEmpty()
                            draft = draft.copy(provider = picked, model = if (picked.isEmpty()) "" else first)
                        },
                    )
                    val models = provider?.models.orEmpty()
                    if (models.isNotEmpty()) {
                        MenuRow(
                            label = tr("Model"),
                            value = models.firstOrNull { it.id == draft.model }?.let { it.label ?: it.id }
                                ?: draft.model.ifEmpty { tr("Not set") },
                            choices = models.map { it.id to (it.label ?: it.id) },
                            onPick = { draft = draft.copy(model = it) },
                        )
                    }
                } else if (catalog == null) {
                    CircularProgressIndicator(color = ConduitColors.Accent, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                } else {
                    Footnote("Couldn't load Hermes' model catalog.")
                }
                if (isCreating) {
                    MenuRow(
                        label = tr("Reasoning"),
                        value = if (draft.reasoning.isEmpty()) tr("Same as Start From") else ReasoningLevel.displayTitle(draft.reasoning),
                        choices = listOf("" to tr("Same as Start From")) + ReasoningLevel.entries.map { it.word to it.title },
                        onPick = { draft = draft.copy(reasoning = it) },
                    )
                    SwitchRow(tr("Share Keys and Accounts"), draft.shareAuth) { draft = draft.copy(shareAuth = it) }
                    Footnote(
                        "Shared keys and accounts stay one set with the main profile, so a sign-in refresh in one never " +
                            "signs the other out. Turn it off for a separate copy.",
                    )
                    SwitchRow(tr("Skip Bundled Skills"), draft.noSkills) { draft = draft.copy(noSkills = it) }
                    Footnote(
                        if (draft.cloneFrom.isBlank()) {
                            tr("A fresh profile starts with Hermes' bundled skills and default tools. Edit the bot afterwards to change them.")
                        } else {
                            "The bot copies the skills, tools and MCP servers of the profile it starts from."
                        },
                    )
                }
                val caps = draft.capabilities
                if (caps != null && !(isCreating && draft.noSkills && draft.cloneFrom.isBlank())) {
                    CapabilityList(tr("Skills"), caps.skills, enabledOverride = !draft.noSkills) { name, on ->
                        draft = draft.copy(capabilities = caps.setEnabled(BotCapabilities.Kind.Skills, name, on))
                    }
                    CapabilityList(tr("Tools"), caps.toolsets) { name, on ->
                        draft = draft.copy(capabilities = caps.setEnabled(BotCapabilities.Kind.Toolsets, name, on))
                    }
                    CapabilityList("MCP", caps.mcpServers) { name, on ->
                        draft = draft.copy(capabilities = caps.setEnabled(BotCapabilities.Kind.McpServers, name, on))
                    }
                } else if (!isCreating && detailsFailed) {
                    Text(tr("Could not load skills, tools or MCP servers."), color = ConduitColors.Attention, fontSize = 13.sp)
                    ActionButton(tr("Try Again"), ConduitColors.Accent) { reloadDetails += 1 }
                }
            }
        }

        ActionButton(
            label = when {
                saving -> if (isCreating) "Creating…" else tr("Saving…")
                isCreating -> tr("Create")
                else -> tr("Save")
            },
            tint = ConduitColors.Accent,
            enabled = canSave,
        ) { save() }
        ActionButton(tr("Cancel"), ConduitColors.TextSecondary, enabled = !saving) { onClose(null) }
    }

    if (namingCategory) {
        AlertDialog(
            onDismissRequest = { namingCategory = false },
            title = { Text(tr("New Category")) },
            text = {
                OutlinedTextField(
                    value = categoryName,
                    onValueChange = { categoryName = it },
                    placeholder = { Text(tr("Category name")) },
                    singleLine = true,
                    colors = sheetFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = BotCategories.clean(categoryName) != null,
                    onClick = {
                        BotCategories.clean(categoryName)?.let { draft = draft.copy(category = it) }
                        namingCategory = false
                    },
                ) { Text(tr("Create")) }
            },
            dismissButton = { TextButton(onClick = { namingCategory = false }) { Text(tr("Cancel")) } },
        )
    }

    confirmModel?.let { message ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text(tr("Use This Model?")) },
            text = { Text(tr(message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmModel = null
                    saving = true
                    scope.launch {
                        val result = if (bot != null) viewModel.confirmModel(bot, draft.provider, draft.model) else BotSaveResult.Saved()
                        saving = false
                        onClose(if (result is BotSaveResult.Saved) null else tr("The model was not saved."))
                    }
                }) { Text(tr("Use Anyway")) }
            },
            dismissButton = {
                TextButton(onClick = {
                    confirmModel = null
                    onClose(tr("The model was not saved."))
                }) { Text(tr("Cancel")) }
            },
        )
    }
}

private fun pictureStatus(bot: BotProfile?, draft: BotEditorDraft): String = when {
    draft.newAvatarPng != null -> tr("New photo chosen")
    draft.removesAvatar -> tr("Photo will be removed")
    bot?.hasAvatar == true -> tr("Photo set")
    else -> tr("No photo")
}

private fun startFromTitle(source: String, roster: List<BotProfile>): String = when {
    source.isEmpty() -> tr("Fresh Profile")
    BotManagement.isDefaultProfile(source) -> tr("Main Profile")
    else -> roster.firstOrNull { it.name == source }?.displayLabel ?: source
}

/** The portrait the editor shows: the picked photo, the bot's stored one, else its face. */
@Composable
private fun EditorPortrait(
    bot: BotProfile?,
    draft: BotEditorDraft,
    preview: Bitmap?,
    stored: androidx.compose.ui.graphics.ImageBitmap?,
    storedMoving: ByteArray?,
    preparing: Boolean,
) {
    val face = StarterFaces.face(draft.face ?: bot?.starterFace ?: 0)
    val color = botColorOf(draft.color ?: bot?.shownColor) ?: toColor(face.rgb)
    Box(Modifier.size(84.dp).clip(botFaceShape()).background(color), contentAlignment = Alignment.Center) {
        val shown = when {
            preview != null -> preview.asImageBitmap()
            draft.removesAvatar -> null
            else -> stored
        }
        if (shown != null) {
            BotPicture(shown, draft.newAvatarPng ?: storedMoving, contentDescription = tr("Picture"))
        } else {
            Canvas(Modifier.size(84.dp)) { drawStarterFace(face) }
        }
        if (preparing) {
            val label = tr("Preparing…")
            Box(Modifier.size(84.dp).background(ConduitColors.Background.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(28.dp).semantics { contentDescription = label }, color = ConduitColors.Accent, strokeWidth = 2.dp)
            }
        }
    }
}

@Composable
private fun PictureButton(
    label: String,
    enabled: Boolean,
    color: androidx.compose.ui.graphics.Color = ConduitColors.Accent,
    onClick: () -> Unit,
) {
    TextButton(onClick = onClick, enabled = enabled) { Text(label, color = if (enabled) color else ConduitColors.TextTertiary) }
}

@Composable
private fun FaceButton(face: StarterFace, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(botFaceShape())
            .background(toColor(face.rgb))
            .border(if (selected) 3.dp else 0.dp, if (selected) ConduitColors.Accent else androidx.compose.ui.graphics.Color.Transparent, botFaceShape())
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(44.dp)) { drawStarterFace(face) }
    }
}

@Composable
private fun SwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(tr(title), color = ConduitColors.TextPrimary, fontSize = 15.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** A Skills, Tools or MCP row (iOS Edit Bot's capability pages): "12 of 20 on", opening to switches. */
@Composable
private fun CapabilityList(
    title: String,
    rows: List<app.conduit.android.data.BotCapability>,
    enabledOverride: Boolean = true,
    onToggle: (String, Boolean) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(tr(title), color = ConduitColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.weight(1f))
        Text(
            if (!enabledOverride) tr("None") else BotCapabilities.onSummary(rows) ?: tr("None"),
            color = ConduitColors.TextSecondary,
            fontSize = 14.sp,
        )
    }
    if (open && enabledOverride && rows.isNotEmpty()) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 320.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            rows.forEach { row ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(row.label ?: row.name, color = ConduitColors.TextPrimary, fontSize = 14.sp, maxLines = 1)
                        if (row.description.isNotBlank()) {
                            Text(tr(row.description), color = ConduitColors.TextSecondary, fontSize = 12.sp, maxLines = 2)
                        }
                    }
                    Switch(checked = row.enabled, onCheckedChange = { onToggle(row.name, it) })
                }
            }
        }
    }
}

/**
 * A picked picture as Desktop stores one (iOS `BotAvatarImage.normalizedPNG`):
 * center-cropped to a square and downsized to [BotManagement.AVATAR_EDGE] px,
 * as a PNG, the form `profiles.set_asset` takes (its cap is 2 MB).
 */
internal object BotPictureNormalizer {
    fun png(context: Context, uri: Uri): ByteArray? = try {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= BotManagement.AVATAR_EDGE * 2) sample *= 2
        val source = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        if (source == null) {
            null
        } else {
            val scaled = AnimatedPicture.squared(source, BotManagement.AVATAR_EDGE)
            scaled.setHasAlpha(source.hasAlpha()) // An opaque photo is stored without alpha.
            ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        }
    } catch (e: Exception) {
        null
    }
}
