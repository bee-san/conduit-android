package app.conduit.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The user's "Let Hermes change settings" choice, on this phone, strictest first (iOS `AgentSettingsMode`). */
enum class AgentSettingsMode(val key: String, val title: String, val summary: String) {
    Off("off", "Off", "Hermes can explain Conduit's settings but can't change them."),
    Ask(
        "ask", "Ask me every time",
        "When you ask Hermes to change a setting, Conduit shows the change and waits for you to approve it.",
    ),
    Small(
        "small", "Small changes without asking",
        "Changes to how voice sounds apply right away with an Undo. Anything that costs money, shares more with a voice model or keeps the microphone on still asks.",
    );

    companion object {
        /** Every change asks until the user says otherwise. */
        fun of(key: String?): AgentSettingsMode = entries.firstOrNull { it.key == key } ?: Ask
    }
}

/**
 * One setting Conduit lets Hermes see (iOS `AgentSettingDescriptor`). [title], [description] and the
 * [choices]' titles are English, for the model; [displayTitle] and [display] are what the user reads.
 * A value is a JSON boolean, or one of the [choices] when the setting has them.
 */
class AgentSetting(
    val key: String,
    private val section: String,
    private val title: String,
    val description: String,
    /** A small change may apply with an Undo; any other asks every time. */
    val isSmall: Boolean,
    /** Each stored value and its title; null for a switch. */
    private val choices: List<Pair<String, String>>?,
    val display: (JsonPrimitive) -> String,
    val read: () -> JsonPrimitive,
    val write: (JsonPrimitive) -> Unit,
) {
    val displayTitle: String get() = tr(title)

    fun accepts(value: JsonPrimitive): Boolean =
        value in (choices?.map { JsonPrimitive(it.first) } ?: listOf(JsonPrimitive(true), JsonPrimitive(false)))

    fun toWire(): JsonObject = buildJsonObject {
        put("key", key)
        put("section", section)
        put("title", title)
        put("description", description)
        put("tier", if (isSmall) "small" else "ask")
        put("kind", if (choices == null) "bool" else "choice")
        choices?.let { list ->
            put("choices", JsonArray(list.map { (value, title) -> buildJsonObject { put("value", value); put("title", title) } }))
        }
        put("value", read())
    }
}

/** A change Hermes asked for, as the plugin hands it back. */
data class AgentSettingRequest(
    val id: String,
    val key: String,
    val value: JsonPrimitive,
    /** The value Hermes saw when it asked. */
    val from: JsonPrimitive?,
    val reason: String,
) {
    companion object {
        fun parse(json: JsonElement): AgentSettingRequest? {
            val fields = json as? JsonObject ?: return null
            fun text(name: String) = (fields[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
            fun value(name: String) = (fields[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }
            return AgentSettingRequest(
                id = text("id")?.takeIf { it.length in 1..64 } ?: return null,
                key = text("key") ?: return null,
                value = value("value") ?: return null,
                from = value("from"),
                reason = text("reason").orEmpty().take(200),
            )
        }
    }
}

/** What becomes of a request, decided on the phone (iOS `AgentSettingDecision`). */
sealed interface AgentSettingDecision {
    /** Apply now, with an Undo. */
    data class Apply(val setting: AgentSetting) : AgentSettingDecision

    /** Ask the user. */
    data class Review(val setting: AgentSetting) : AgentSettingDecision

    /** Answer the plugin without changing anything. */
    data class Answer(val status: String, val note: String) : AgentSettingDecision

    companion object {
        /** Checks a request against this phone's own list and the user's [mode], never the tier the request claims. */
        fun of(request: AgentSettingRequest, setting: AgentSetting?, mode: AgentSettingsMode): AgentSettingDecision {
            if (setting == null || !setting.accepts(request.value)) {
                return Answer("refused", "Conduit doesn't let Hermes change this setting to that value.")
            }
            val current = setting.read()
            return when {
                mode == AgentSettingsMode.Off -> Answer("refused", "The user turned off Hermes changing Conduit settings.")
                current == request.value -> Answer("applied", "It already had that value.")
                request.from != null && request.from != current ->
                    Answer("conflict", "The user changed this setting after Hermes read it; the user's value was kept.")
                mode == AgentSettingsMode.Small && setting.isSmall -> Apply(setting)
                else -> Review(setting)
            }
        }
    }
}
