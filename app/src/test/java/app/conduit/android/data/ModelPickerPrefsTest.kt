package app.conduit.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Device-local model chooser state, after the iOS model picker's preferences. */
class ModelPickerPrefsTest {

    private fun model(id: String, label: String? = null) = ModelInfo(id, label, false)

    private fun provider(
        name: String,
        vararg models: ModelInfo,
        displayName: String? = null,
        aliases: List<String> = emptyList(),
    ) = ProviderInfo(name, models.toList(), displayName, aliases)

    private fun ModelQuickPicks.togglePin(slug: String, model: String) = togglePin(provider(slug), model)

    private fun ModelQuickPicks.isPinned(slug: String, model: String) = isPinned(provider(slug), model)

    // --- visibility ---

    @Test
    fun `model keys use the unit separator and normalized provider`() {
        assertEquals("\u001F", ModelVisibility.SEPARATOR)
        assertEquals(1, ModelVisibility.SEPARATOR.length)
        assertEquals("openai\u001FGPT-5", ModelVisibility.modelKey("  OpenAI ", "GPT-5"))
    }

    @Test
    fun `hiding and unhiding a provider preserves its model choices`() {
        val visibility = ModelVisibility()
            .setModelHidden("OpenAI", "gpt-5", true)
            .setModelHidden("openai", "gpt-4", true)
            .setProviderHidden(" OpenAI ", true)
        assertEquals(setOf("openai"), visibility.hiddenProviders)
        assertTrue(visibility.isProviderHidden("openai"))
        assertTrue(visibility.isModelHidden("OPENAI", "gpt-5"))
        assertEquals(setOf("openai\u001Fgpt-5", "openai\u001Fgpt-4"), visibility.hiddenModels)

        val unhidden = visibility.setProviderHidden("OpenAI", false)
        assertFalse(unhidden.isProviderHidden("openai"))
        assertTrue(unhidden.hiddenProviders.isEmpty())
        assertTrue(unhidden.isModelHidden("OpenAI", "gpt-5"))
        assertTrue(unhidden.isModelHidden("openai", "gpt-4"))
        assertEquals(visibility.hiddenModels, unhidden.hiddenModels)
    }

    @Test
    fun `model hide and unhide updates the stored key`() {
        val hidden = ModelVisibility().setModelHidden(" OpenAI ", "GPT-5", true)
        assertEquals(setOf("openai\u001FGPT-5"), hidden.hiddenModels)
        assertTrue(hidden.isModelHidden("openai", "GPT-5"))
        assertFalse(hidden.isModelHidden("openai", "gpt-5"))

        val shown = hidden.setModelHidden("OPENAI", "GPT-5", false)
        assertFalse(shown.isModelHidden("openai", "GPT-5"))
        assertTrue(shown.hiddenModels.isEmpty())
    }

    @Test
    fun `isHidden is the union of provider and model hidden`() {
        val modelHidden = ModelVisibility().setModelHidden("openai", "gpt-5", true)
        assertTrue(modelHidden.isHidden("openai", "gpt-5"))
        assertFalse(modelHidden.isHidden("openai", "gpt-4"))

        val providerHidden = ModelVisibility().setProviderHidden("openai", true)
        assertTrue(providerHidden.isHidden("OpenAI", "anything"))
        assertTrue(providerHidden.isHidden("openai", "gpt-5"))
    }

    @Test
    fun `visible filters providers and models in order and drops empty rows`() {
        val openai = provider("openai", model("gpt-5"), model("gpt-4"))
        val anthropic = provider("anthropic", model("claude", "Claude"))
        val hidden = provider("hidden", model("x"))
        val emptied = provider("emptied", model("only"))
        val empty = provider("empty")
        val visibility = ModelVisibility()
            .setModelHidden("openai", "gpt-5", true)
            .setModelHidden("hidden", "x", true)
            .setProviderHidden("hidden", true)
            .setModelHidden("emptied", "only", true)

        val visible = visibility.visible(listOf(openai, anthropic, hidden, emptied, empty))

        assertEquals(listOf("openai", "anthropic"), visible.map { it.name })
        assertEquals(listOf("gpt-4"), visible[0].models.map { it.id })
        assertEquals(listOf("claude"), visible[1].models.map { it.id })
        // A hidden provider's model entries stay in the stored set.
        assertTrue(visibility.hiddenModels.contains("hidden\u001Fx"))
    }

    @Test
    fun `hiding a list of models leaves other providers alone and can be undone`() {
        val visibility = ModelVisibility()
            .setModelHidden("anthropic", "claude", true)
            .setModelsHidden("OpenAI", listOf("gpt-5", "gpt-4"), true)
        assertEquals(setOf("anthropic\u001Fclaude", "openai\u001Fgpt-5", "openai\u001Fgpt-4"), visibility.hiddenModels)

        val shown = visibility.setModelsHidden("openai", listOf("gpt-5", "gpt-4"), false)
        assertEquals(setOf("anthropic\u001Fclaude"), shown.hiddenModels)
    }

    @Test
    fun `folding a provider is remembered apart from hiding it`() {
        val folded = ModelVisibility().toggleCollapsed(" OpenAI ")
        assertTrue(folded.isCollapsed("openai"))
        assertFalse(folded.isCollapsed("anthropic"))
        assertFalse(folded.isProviderHidden("openai"))
        assertEquals(folded, ModelPickerPrefs.decodeVisibility(ModelPickerPrefs.encodeVisibility(folded)))
        assertEquals(ModelVisibility(), folded.toggleCollapsed("openai"))
    }

    // --- quick picks ---

    @Test
    fun `togglePin appends in order and removes without duplicates`() {
        val first = ModelQuickPicks().togglePin("OpenAI", "gpt-5")
        val second = first.togglePin("openai", "gpt-4")
        assertEquals(listOf("gpt-5", "gpt-4"), second.pinned.map { it.model })
        assertTrue(second.isPinned(" OPENAI ", "gpt-5"))
        assertFalse(second.isPinned("anthropic", "gpt-5"))
        assertTrue(ModelQuickPick(" OpenAI ", "gpt-5").sameAs(ModelQuickPick("openai", "gpt-5")))
        assertFalse(ModelQuickPick("openai", "gpt-5").sameAs(ModelQuickPick("openai", "GPT-5")))

        val duplicated = second.copy(pinned = second.pinned + ModelQuickPick(" openai ", "gpt-5"))
        val removed = duplicated.togglePin("openai", "gpt-5")
        assertEquals(listOf("gpt-4"), removed.pinned.map { it.model })
        assertFalse(removed.isPinned("openai", "gpt-5"))
        assertTrue(removed.togglePin("openai", "gpt-4").pinned.isEmpty())
    }

    @Test
    fun `recordSwitch puts the model switched to first, the one left next, and handles null or equal picks`() {
        val a = ModelQuickPick("openai", "a")
        val b = ModelQuickPick("OpenAI", "b")
        val pinned = listOf(ModelQuickPick("anthropic", "claude"))
        val picks = ModelQuickPicks(pinned = pinned)

        val fromNull = picks.recordSwitch(a, null)
        assertEquals(listOf(a), fromNull.recent)
        assertEquals(pinned, fromNull.pinned)

        val fromSame = fromNull.recordSwitch(ModelQuickPick("openai", "a"), ModelQuickPick("OPENAI", "a"))
        assertEquals(listOf(a), fromSame.recent)

        val switched = fromNull.recordSwitch(b, a)
        assertEquals(listOf(b, a), switched.recent)
        assertEquals(pinned, switched.pinned)
    }

    @Test
    fun `recordSwitch dedupes against existing entries and caps the recent list`() {
        val existing = (1..8).map { ModelQuickPick("p", "m$it") }
        val picks = ModelQuickPicks(pinned = listOf(ModelQuickPick("p", "pin")), recent = existing)

        val deduped = picks.recordSwitch(to = existing[4], from = existing[1])
        assertEquals(
            listOf("m5", "m2", "m1", "m3", "m4", "m6", "m7", "m8"),
            deduped.recent.map { it.model },
        )

        val capped = picks.recordSwitch(
            to = ModelQuickPick("p", "new-to"),
            from = ModelQuickPick("p", "new-from"),
        )
        assertEquals(
            listOf("new-to", "new-from", "m1", "m2", "m3", "m4", "m5", "m6"),
            capped.recent.map { it.model },
        )
        assertEquals(8, capped.recent.size)
        assertEquals(8, ModelQuickPicks.RECENT_LIMIT)
        assertEquals(picks.pinned, capped.pinned)
    }

    @Test
    fun `togglePin and recordSwitch ignore blank providers and models`() {
        val picks = ModelQuickPicks(
            pinned = listOf(ModelQuickPick("openai", "gpt-5")),
            recent = listOf(ModelQuickPick("anthropic", "claude")),
        )
        assertEquals(picks, picks.togglePin("", "gpt-5"))
        assertEquals(picks, picks.togglePin("openai", " "))
        assertEquals(picks, picks.togglePin("  ", "\t"))

        assertEquals(picks, picks.recordSwitch(ModelQuickPick("", ""), null))
        assertEquals(picks, picks.recordSwitch(ModelQuickPick(" ", "m"), ModelQuickPick("", "n")))
        assertEquals(picks, picks.recordSwitch(ModelQuickPick("", "m"), null))

        val to = ModelQuickPick("openai", "b")
        val from = ModelQuickPick("openai", "a")
        assertEquals(listOf(to), ModelQuickPicks().recordSwitch(to, ModelQuickPick("", "a")).recent)
        assertEquals(listOf(to), ModelQuickPicks().recordSwitch(to, ModelQuickPick("openai", " ")).recent)
        assertEquals(listOf(from), ModelQuickPicks().recordSwitch(ModelQuickPick(" ", "b"), from).recent)
    }

    @Test
    fun `recentRows excludes pinned, current and unlisted entries and caps at three`() {
        val listed = provider("p", *listOf("r1", "pin", "cur", "r2", "r3", "r4").map { model(it) }.toTypedArray())
        val pinned = ModelQuickPick("p", "pin")
        val recent = listOf(
            ModelQuickPick("p", "r1"),
            ModelQuickPick("p", "gone"),
            ModelQuickPick("removed", "r1"),
            pinned,
            ModelQuickPick("p", "cur"),
            ModelQuickPick("p", "r2"),
            ModelQuickPick("p", "r3"),
            ModelQuickPick("p", "r4"),
        )
        val picks = ModelQuickPicks(pinned = listOf(pinned), recent = recent)

        assertEquals(
            listOf("r1", "r2", "r3"),
            picks.recentRows(listOf(listed), ModelQuickPick("P", "cur")).map { it.model.id },
        )
        assertEquals(3, ModelQuickPicks.RECENT_SHOWN)
    }

    @Test
    fun `pinnedRows keeps pin order and provider, and skips models the list lacks`() {
        val openrouter = provider("openrouter", model("opus"), model("sonnet"), aliases = listOf("custom:openrouter"))
        val zai = provider("zai", model("glm"), model("opus"))
        val picks = ModelQuickPicks()
            .togglePin("zai", "glm")
            .togglePin("zai", "gone")
            .togglePin("custom:openrouter", "sonnet")
            .togglePin("openrouter", "opus")

        assertEquals(
            listOf("zai" to "glm", "openrouter" to "sonnet", "openrouter" to "opus"),
            picks.pinnedRows(listOf(openrouter, zai)).map { it.provider.name to it.model.id },
        )
        // A pin saved under an alias is that row's own, and unpins with it.
        assertTrue(picks.isPinned(openrouter, "sonnet"))
        assertFalse(picks.togglePin(openrouter, "sonnet").isPinned(openrouter, "sonnet"))
        // A model hidden with Edit stays pinned but isn't shown.
        val visibility = ModelVisibility().setProviderHidden("openrouter", true)
        assertEquals(listOf("glm"), picks.pinnedRows(visibility.visible(listOf(openrouter, zai))).map { it.model.id })
        assertTrue(picks.isPinned("openrouter", "opus"))
    }

    // --- search ---

    @Test
    fun `modelSearchQuery lowercases splits dedupes and keeps order`() {
        assertEquals(listOf("gpt", "4o", "openai"), modelSearchQuery("  GPT   gpt\n4O\tOpenAI  "))
        assertTrue(modelSearchQuery(" \t\n ").isEmpty())
    }

    @Test
    fun `search matches every word across model and provider fields`() {
        val providers = listOf(
            provider(
                "vendor-a",
                model("model-one", "Fast Thing"),
                model("model-two", "Deep Thinker"),
                displayName = "Studio Alpha",
                aliases = listOf("alias-a"),
            ),
            provider(
                "vendor-b",
                model("model-three", "Smart Model"),
                displayName = "Studio Beta",
                aliases = listOf("alias-b"),
            ),
        )

        assertEquals(listOf("model-one"), modelSearchMatches("vendor-a fast", providers).map { it.model.id })
        assertEquals(listOf("model-two"), modelSearchMatches("alpha deep", providers).map { it.model.id })
        assertEquals(listOf("model-three"), modelSearchMatches("model-three smart", providers).map { it.model.id })
        assertEquals(listOf("model-three"), modelSearchMatches("studio beta model-three", providers).map { it.model.id })
        assertEquals(listOf("model-three"), modelSearchMatches("ALIAS-B smart", providers).map { it.model.id })
        assertEquals(
            listOf("model-one", "model-two", "model-three"),
            modelSearchMatches("model vendor", providers).map { it.model.id },
        )
        assertTrue(modelSearchMatches("fast deep", providers).isEmpty())
    }

    @Test
    fun `search excludes hidden providers and models when includeHidden is false`() {
        val providers = listOf(
            provider("vendor-a", model("model-one"), model("model-two")),
            provider("vendor-b", model("model-three")),
        )
        val visibility = ModelVisibility()
            .setModelHidden("vendor-a", "model-one", true)
            .setProviderHidden("vendor-b", true)

        assertEquals(
            listOf("model-one", "model-two", "model-three"),
            modelSearchMatches("model", providers, visibility).map { it.model.id },
        )
        assertEquals(
            listOf("model-one", "model-two", "model-three"),
            modelSearchMatches("model", providers, visibility, includeHidden = true).map { it.model.id },
        )
        assertEquals(
            listOf("model-two"),
            modelSearchMatches("model", providers, visibility, includeHidden = false).map { it.model.id },
        )
        assertEquals(
            listOf("model-one", "model-two", "model-three"),
            modelSearchMatches("model", providers, null, includeHidden = false).map { it.model.id },
        )
    }

    @Test
    fun `empty search query returns no matches`() {
        val providers = listOf(provider("vendor", model("model-one")))
        assertTrue(modelSearchMatches("", providers).isEmpty())
        assertTrue(modelSearchMatches(" \t\n ", providers).isEmpty())
    }

    @Test
    fun `typed id accepts one unlisted word and rejects listed, blank or multi word ids`() {
        val providers = listOf(
            provider("openai", model("openai/gpt-oss:20b"), model("gpt-5")),
        )

        assertEquals("custom/model", modelSearchTypedID("  custom/model  ", providers))
        // A model id never has a space (iOS `modelSearchTypedID`), so several words are only a search.
        assertNull(modelSearchTypedID("  my custom:20b ", providers))
        assertNull(modelSearchTypedID("  GPT-5 ", providers))
        assertNull(modelSearchTypedID("  openai/gpt-oss:20b ", providers))
        assertNull(modelSearchTypedID("   ", providers))
        assertNull(modelSearchTypedID("custom\nid", providers))
    }

    @Test
    fun `typed id providers put preferred first and skip blank or model-less input`() {
        val a = provider("a", model("a1"))
        val empty = provider("empty")
        val b = provider("b", model("b1"), aliases = listOf("bee"))
        val c = provider("c", model("c1"))

        assertEquals(
            listOf("b", "a", "c"),
            modelSearchTypedIDProviders("custom", listOf(a, empty, b, c), "BEE").map { it.name },
        )
        assertEquals(
            listOf("a", "b", "c"),
            modelSearchTypedIDProviders("custom", listOf(a, empty, b, c), "unknown").map { it.name },
        )
        assertEquals(
            listOf("a", "b", "c"),
            modelSearchTypedIDProviders("custom", listOf(a, empty, b, c), null).map { it.name },
        )
        assertTrue(modelSearchTypedIDProviders("  ", listOf(a, b), "a").isEmpty())
        assertTrue(modelSearchTypedIDProviders("custom", listOf(empty), "a").isEmpty())
    }

    // --- persistence codecs ---

    @Test
    fun `codecs round trip and garbage decodes to defaults`() {
        assertEquals("default", ModelPickerPrefs.bucket(null))
        assertEquals("default", ModelPickerPrefs.bucket("   "))
        assertEquals("dash-1", ModelPickerPrefs.bucket("  dash-1  "))
        assertEquals("visibility_dash-1", ModelPickerPrefs.visibilityKey("dash-1"))
        assertEquals("quick_picks_dash-1", ModelPickerPrefs.quickPicksKey("dash-1"))

        val visibility = ModelVisibility()
            .setProviderHidden("OpenAI", true)
            .setModelHidden("Anthropic", "claude", true)
        val visibilityJson = ModelPickerPrefs.encodeVisibility(visibility)
        assertEquals(visibility, ModelPickerPrefs.decodeVisibility(visibilityJson))
        assertEquals(visibilityJson, ModelPickerPrefs.encodeVisibility(visibility))
        assertEquals(ModelVisibility(), ModelPickerPrefs.decodeVisibility(null))
        assertEquals(ModelVisibility(), ModelPickerPrefs.decodeVisibility("not json"))
        assertEquals(ModelVisibility(), ModelPickerPrefs.decodeVisibility("[1,2]"))

        val picks = ModelQuickPicks(
            pinned = listOf(ModelQuickPick("openai", "gpt-5")),
            recent = listOf(ModelQuickPick("anthropic", "claude")),
        )
        val picksJson = ModelPickerPrefs.encodeQuickPicks(picks)
        assertEquals(picks, ModelPickerPrefs.decodeQuickPicks(picksJson))
        assertEquals(picksJson, ModelPickerPrefs.encodeQuickPicks(picks))
        assertEquals(ModelQuickPicks(), ModelPickerPrefs.decodeQuickPicks(null))
        assertEquals(ModelQuickPicks(), ModelPickerPrefs.decodeQuickPicks("{broken"))
        assertEquals(ModelQuickPicks(), ModelPickerPrefs.decodeQuickPicks("[]"))
    }
}
