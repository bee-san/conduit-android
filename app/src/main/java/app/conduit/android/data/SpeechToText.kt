package app.conduit.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * One profile's Hermes speech-to-text (`stt`) config as the picker reads it:
 * the recognizer it names (`stt.provider`) and the choices Hermes offers for
 * that profile (built-ins plus user-defined command providers such as
 * `qwen3`). Blank or non-string values read as unset.
 */
data class SpeechToTextConfig(
    /** `stt.provider`, trimmed; null when the profile sets none. */
    val provider: String?,
    /** `stt.provider` choices from the schema, non-blank and distinct, with [provider] appended if missing. */
    val options: List<String>,
) {
    companion object {
        fun parse(config: JsonObject, schema: ProfileConfigSchema): SpeechToTextConfig {
            val stt = config["stt"] as? JsonObject
            val provider = stt?.sttString("provider")?.trim()?.takeIf { it.isNotEmpty() }
            val options = schema["stt.provider"]?.options.orEmpty()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .let { list -> if (provider != null && provider !in list) list + provider else list }
            return SpeechToTextConfig(provider, options)
        }

        /**
         * [config] with only `stt.provider` set to [provider], keeping every
         * other key, including `stt.providers` and the rest of `stt`.
         */
        fun withProvider(config: JsonObject, provider: String): JsonObject {
            val stt = (config["stt"] as? JsonObject)?.toMutableMap() ?: mutableMapOf()
            stt["provider"] = JsonPrimitive(provider)
            val out = config.toMutableMap()
            out["stt"] = JsonObject(stt)
            return JsonObject(out)
        }
    }
}

/** The host reads and the one recognizer write the picker needs, for one profile. */
interface SpeechToTextBackend {
    suspend fun load(profile: String): SpeechToTextConfig

    /** Writes [provider] as the profile's speech recognizer and re-reads the config it landed in. */
    suspend fun pick(profile: String, provider: String): SpeechToTextConfig
}

/**
 * The picker over [ProfileConfigApi]: a read is `GET /api/config` plus the
 * profile's schema for the choices, and a pick rides the shared config write
 * queue, changing only `stt.provider`, then re-reads the config so a pick is
 * only ever shown once Hermes holds it.
 */
class SpeechToTextApi(private val config: ProfileConfigApi) : SpeechToTextBackend {

    override suspend fun load(profile: String): SpeechToTextConfig {
        val profileConfig = config.readConfig(profile)
        val schema = config.schema(profile)
        return SpeechToTextConfig.parse(profileConfig, schema)
    }

    override suspend fun pick(profile: String, provider: String): SpeechToTextConfig {
        config.update(profile) { cfg -> SpeechToTextConfig.withProvider(cfg, provider) }
        return load(profile)
    }
}

/**
 * The state behind Settings > Voice's "Listens with" picker: the Hermes
 * speech recognizer (`stt.provider`) for each bot, or for all bots at once.
 * A pick only becomes the shown provider once the re-read after the write
 * confirms it; a failed write or a different answer keeps the previous
 * provider and names the bot in [State.saveFailed].
 */
class SpeechToTextModel(
    private val scope: CoroutineScope,
    private val backend: SpeechToTextBackend,
    /** The active bot the caller named; always part of the roster. */
    private val initialProfile: String,
    /** The host's bot roster, ordered by the caller. A failed or empty roster falls back to [initialProfile]. */
    private val loadProfiles: suspend () -> List<String>,
) {
    data class State(
        /** The bots the picker offers; the active profile alone until the roster lands. */
        val profiles: List<String> = emptyList(),
        /** The bot being set; null means All bots. */
        val selectedProfile: String? = null,
        /** Each loaded bot's config, keyed by profile. */
        val byProfile: Map<String, SpeechToTextConfig> = emptyMap(),
        val loading: Boolean = true,
        /** Bots whose read failed. */
        val loadFailed: Set<String> = emptySet(),
        /** The provider whose write is out, if any. */
        val savingProvider: String? = null,
        /** Bots whose pick failed or was never read. */
        val saveFailed: List<String> = emptyList(),
        /** Bots that don't offer the picked provider on Hermes, so they were not written. */
        val unavailable: List<String> = emptyList(),
    ) {
        /** True when every bot in the roster loaded. */
        val allLoaded: Boolean
            get() = profiles.isNotEmpty() && profiles.all { it in byProfile }

        /** True when every bot loaded and their providers differ. */
        val mixed: Boolean
            get() = allLoaded && profiles.map { byProfile[it]?.provider }.distinct().size > 1

        /** The choices shown: the selected bot's own, or the union across loaded bots for All bots. */
        val options: List<String>
            get() {
                val selected = selectedProfile
                if (selected != null) return byProfile[selected]?.options.orEmpty()
                val union = mutableListOf<String>()
                for (profile in profiles) {
                    for (option in byProfile[profile]?.options.orEmpty()) {
                        if (option !in union) union += option
                    }
                }
                return union
            }

        /** The shown selection: the selected bot's provider, or the shared one for All bots. */
        val selectedProvider: String?
            get() {
                val selected = selectedProfile
                if (selected != null) return byProfile[selected]?.provider
                if (!allLoaded) return null
                val provider = byProfile[profiles.first()]?.provider ?: return null
                return provider.takeIf { p -> profiles.all { byProfile[it]?.provider == p } }
            }
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Reads the roster, then every bot's config concurrently. One bot failing never hides the others. */
    fun load() {
        _state.update { it.copy(loading = true, loadFailed = emptySet()) }
        scope.launch {
            val roster = try {
                val loaded = loadProfiles()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                if (loaded.any { it.equals(initialProfile, ignoreCase = true) }) loaded
                else listOf(initialProfile) + loaded
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                listOf(initialProfile)
            }
            _state.update { current ->
                val selected = when {
                    roster.size == 1 -> roster.single()
                    current.selectedProfile != null && current.selectedProfile in roster -> current.selectedProfile
                    else -> null
                }
                current.copy(profiles = roster, selectedProfile = selected, loading = true)
            }
            coroutineScope {
                roster.forEach { profile ->
                    launch {
                        try {
                            val loaded = backend.load(profile)
                            _state.update { it.copy(byProfile = it.byProfile + (profile to loaded)) }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (t: Throwable) {
                            _state.update {
                                it.copy(
                                    byProfile = it.byProfile - profile,
                                    loadFailed = it.loadFailed + profile,
                                )
                            }
                        }
                    }
                }
            }
            _state.update { it.copy(loading = false) }
        }
    }

    /** Shows [profile]'s bot, or All bots for null; unknown bots are ignored. */
    fun select(profile: String?) {
        val current = _state.value
        if (profile == null) {
            if (current.profiles.size <= 1) return
        } else if (profile !in current.profiles) {
            return
        }
        _state.update {
            it.copy(
                selectedProfile = profile,
                saveFailed = emptyList(),
                unavailable = emptyList(),
            )
        }
    }

    /**
     * Picks [provider] for the selected bot, or every bot in the roster for
     * All bots. Bots that lack it in their own options are skipped and listed
     * in [State.unavailable]; bots whose config was never read go to
     * [State.saveFailed]. Writes run one after another and a failure never
     * stops the rest.
     */
    fun pick(provider: String) {
        val current = _state.value
        if (current.loading || current.savingProvider != null) return
        if (provider !in current.options) return
        val targets = current.selectedProfile?.let { listOf(it) } ?: current.profiles
        _state.update {
            it.copy(
                savingProvider = provider,
                saveFailed = emptyList(),
                unavailable = emptyList(),
            )
        }
        scope.launch {
            try {
                for (target in targets) {
                    val config = _state.value.byProfile[target]
                    if (config == null) {
                        addSaveFailed(target)
                        continue
                    }
                    if (config.provider == provider) continue
                    if (provider !in config.options) {
                        _state.update { it.copy(unavailable = it.unavailable + target) }
                        continue
                    }
                    try {
                        val confirmed = backend.pick(target, provider)
                        if (confirmed.provider == provider) {
                            _state.update { it.copy(byProfile = it.byProfile + (target to confirmed)) }
                        } else {
                            addSaveFailed(target)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        addSaveFailed(target)
                    }
                }
            } finally {
                _state.update { it.copy(savingProvider = null) }
            }
        }
    }

    /** Re-reads the roster and every bot (the load-error notice's Check). */
    fun retry() = load()

    private fun addSaveFailed(profile: String) {
        _state.update {
            if (profile in it.saveFailed) it else it.copy(saveFailed = it.saveFailed + profile)
        }
    }
}

/** The picker's display name for a Hermes speech recognizer id; unknown ids are returned as written. */
fun speechToTextName(id: String): String = when (id) {
    "local" -> "Local Whisper"
    "openai" -> "OpenAI"
    "groq" -> "Groq"
    "mistral" -> "Mistral"
    "xai" -> "xAI"
    "elevenlabs" -> "ElevenLabs"
    "gemini" -> "Gemini"
    "deepinfra" -> "DeepInfra"
    "nous" -> "Nous Subscription"
    "local_command" -> "Local command"
    else -> id
}

private fun JsonObject.sttString(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
