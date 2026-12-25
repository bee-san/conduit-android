package app.conduit.android.data

import app.conduit.android.proto.SessionSummary
import java.util.Locale

/**
 * Where a chat came from, in the order the Chats filter lists them (iOS `SessionSource`). [id] is
 * iOS's name for it, which the person's devices share. iOS's Voice Jobs are left out, as jobs are.
 */
enum class SessionSource(val id: String, private val labelEn: String) {
    Chat("chat", "Chat"),

    /** A saved live call; never a Hermes source, `Parse.dashboardSessions` names it. */
    Voice("voice", "Voice"),
    Discord("discord", "Discord"),
    Telegram("telegram", "Telegram"),
    Slack("slack", "Slack"),
    WhatsApp("whatsapp", "WhatsApp"),
    Signal("signal", "Signal"),
    IMessage("imessage", "iMessage"),
    Matrix("matrix", "Matrix"),
    Mattermost("mattermost", "Mattermost"),
    Teams("teams", "Microsoft Teams"),
    GoogleChat("google_chat", "Google Chat"),
    Email("email", "Email"),
    Sms("sms", "SMS"),
    Irc("irc", "IRC"),
    Line("line", "LINE"),
    SimpleX("simplex", "SimpleX"),
    WeChat("weixin", "WeChat"),
    WeCom("wecom", "WeCom"),
    Feishu("feishu", "Feishu"),
    DingTalk("dingtalk", "DingTalk"),
    QQ("qqbot", "QQ"),
    Yuanbao("yuanbao", "Yuanbao"),
    Buzz("buzz", "Buzz"),
    Raft("raft", "Raft"),
    Ntfy("ntfy", "ntfy"),
    A2A("a2a", "A2A"),
    Api("api", "API"),
    Webhook("webhook", "Webhook"),
    Cron("cron", "Cron"),
    Other("other", "Other"),
    ;

    /** An app is called the same in every language. */
    val label: String
        get() = when (this) {
            Chat, Voice, Email, Webhook, Cron, Other -> tr(labelEn)
            else -> labelEn
        }

    /** Whether Show in Chats offers it: another app's chats, not Conduit's own, its calls or scheduled runs. */
    val canBeHidden: Boolean get() = this != Chat && this != Voice && this != Cron

    companion object {
        private val byId = entries.associateBy { it.id }

        /** Hermes' other names for them: a platform with two backends is one source. */
        private val aliases = mapOf(
            "whatsapp_cloud" to WhatsApp,
            "bluebubbles" to IMessage,
            "photon" to IMessage,
            "wecom_callback" to WeCom,
            "msgraph_webhook" to Webhook,
            "api-server" to Api,
            "api_server" to Api,
            "server" to Api,
        )

        /**
         * What Hermes calls chats started in Conduit, Hermes Desktop, the dashboard or a terminal. iOS's
         * list lacks `gui`, but Conduit starts its chats under that name (`Connection.createSession`).
         */
        private val ownChats = setOf(
            "", "gui", "desktop", "gateway", "tui", "web", "dashboard", "mobile", "cli", "local", "default", "unknown",
        )

        fun withId(id: String): SessionSource? = byId[id]

        /** The source Hermes' [name] stands for. A platform this app doesn't know yet is Other, not a guess. */
        fun of(name: String?): SessionSource {
            val key = name.orEmpty().trim().lowercase(Locale.ROOT)
            return if (key in ownChats) Chat else aliases[key] ?: byId[key] ?: Other
        }
    }
}

val SessionSummary.chatSource: SessionSource get() = SessionSource.of(source)
