package app.conduit.android.voice

import app.conduit.android.data.tr

/**
 * Hears a live call's user ask to end it (iOS `VoiceSpokenCommands`, `Shared/WatchVoice/VoiceSpokenCommands.swift`).
 * Conservative on purpose: the whole utterance has to be such a phrase, give or take courtesies around it, so
 * "goodbye to the old server" is never one.
 */
object VoiceSpokenCommands {
    /** Asking to hang up, in English, whatever the app language. */
    private val HANG_UP_PHRASES = listOf(
        "hang up", "end the call", "end this call", "end call",
        "end the conversation", "end this conversation", "close the call",
        "you can hang up", "go ahead and hang up",
    )

    /** Pairs come before their single words, so that "for now" goes as a whole. */
    private val LEADING_COURTESIES = listOf(
        listOf("all", "right"), listOf("thank", "you"),
        listOf("ok"), listOf("okay"), listOf("alright"), listOf("thanks"), listOf("cool"), listOf("great"),
        listOf("well"), listOf("so"), listOf("please"), listOf("好的"), listOf("好"), listOf("谢谢"),
    )
    private val TRAILING_COURTESIES = listOf(
        listOf("for", "now"), listOf("thank", "you"),
        listOf("thanks"), listOf("now"), listOf("then"), listOf("please"), listOf("谢谢"),
    )

    /** "End call:" at the start of a GPT-Live delegation: the model, having said goodbye, asks to close the call. */
    private val END_CALL_MARKER = Regex("""^\s*end[ -]?(?:(?:the|this)\s+)?call\s*:""", RegexOption.IGNORE_CASE)
    private val SEPARATORS = Regex("""[\s\p{P}&&[^']]+""")

    /** The app language's own goodbyes ("goodbye", "that's all"), as iOS ships them. */
    fun endPhrases(): List<String> =
        tr("Built-in end conversation phrases", "goodbye|bye|end conversation|that's all").split('|')

    fun isEndCallMarker(request: String): Boolean = END_CALL_MARKER.containsMatchIn(request)

    /**
     * True when [utterance], all of it, asks to end the call. Spaces and punctuation don't count ("Good bye." is
     * "goodbye"), and up to three phrases may follow each other ("Bye. Goodbye.").
     */
    fun asksToEndCall(utterance: String, endPhrases: List<String> = endPhrases()): Boolean {
        val spoken = key(utterance)
        val phrases = (endPhrases + HANG_UP_PHRASES).map(::key).filter { it.isNotEmpty() }.toSet()
        return spoken.isNotEmpty() && isSequence(spoken, phrases, upTo = 3)
    }

    private fun isSequence(text: String, phrases: Set<String>, upTo: Int): Boolean = upTo > 0 && phrases.any { phrase ->
        text.startsWith(phrase) &&
            (text.length == phrase.length || isSequence(text.substring(phrase.length), phrases, upTo - 1))
    }

    /** [text]'s words without courtesies, case, spaces and punctuation. */
    private fun key(text: String): String {
        var words = text.lowercase().replace('\u2019', '\'').split(SEPARATORS).map { it.trim('\'') }.filter { it.isNotEmpty() }
        while (true) {
            val lead = LEADING_COURTESIES.firstOrNull { words.size > it.size && words.take(it.size) == it }
            val trail = TRAILING_COURTESIES.firstOrNull { words.size > it.size && words.takeLast(it.size) == it }
            words = when {
                lead != null -> words.drop(lead.size)
                trail != null -> words.dropLast(trail.size)
                else -> return words.joinToString("")
            }
        }
    }
}
