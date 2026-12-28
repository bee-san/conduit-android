package app.conduit.android.assistant

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Looper
import android.provider.Settings
import android.service.voice.VoiceInteractionSession
import app.conduit.android.data.*
import app.conduit.android.net.SocketState
import app.conduit.android.proto.ConnectionActivity
import app.conduit.android.proto.StreamEvent
import app.conduit.android.push.VisibleChat
import app.conduit.android.ui.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AssistantScreenContextDeliveryTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val store = AssistantContextStore()

    @Before fun setUp() {
        AppStrings.resolver = null; AssistantActivityTestHooks.reset()
        AssistantActivityTestHooks.signedIn = true; AssistantActivityTestHooks.locked = false
        AssistantActivityTestHooks.keyguardLocked = false; AssistantActivityTestHooks.contextStore = store
    }

    @After fun tearDown() {
        store.clear(); AssistantActivityTestHooks.reset()
        VisibleChat.clear(); VisibleChat.clearOverlay(); AppStrings.resolver = null
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun awaitUntil(done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000L
        while (!done() && System.currentTimeMillis() < deadline) { idle(); Thread.sleep(15L) }
        idle()
    }

    private fun withReadyActivity(token: String, chat: ChatViewModel, lockScreen: Boolean = false, block: (AssistantActivity) -> Unit) {
        val intent = Intent(app, AssistantActivity::class.java).setAction(Intent.ACTION_ASSIST).putExtra(AssistantActivity.EXTRA_TOKEN, token)
        val controller = Robolectric.buildActivity(AssistantActivity::class.java, intent).setup()
        idle()
        val activity = controller.get().apply { lockScreenMode = lockScreen; session = AssistantSession(chat, "default"); loadingConversation = false }
        try { block(activity) } finally { controller.pause().stop().destroy() }
    }

    @Test fun `systemScreenAccess reads android assist structure and screenshot toggles`() {
        val r = app.contentResolver
        AssistantRole.systemScreenAccess(app).let { assertNull(it.textEnabled); assertNull(it.screenshotEnabled); assertFalse(it.anyDisabled) }
        Settings.Secure.putInt(r, "assist_structure_enabled", 0); Settings.Secure.putInt(r, "assist_screenshot_enabled", 0)
        AssistantRole.systemScreenAccess(app).let { assertTrue(it.allDisabled); assertTrue(it.anyDisabled) }
        Settings.Secure.putInt(r, "assist_structure_enabled", 1)
        AssistantRole.systemScreenAccess(app).let { assertFalse(it.allDisabled); assertTrue(it.anyDisabled); assertEquals(true, it.textEnabled); assertEquals(false, it.screenshotEnabled) }
        Settings.Secure.putInt(r, "assist_screenshot_enabled", 1)
        assertFalse(AssistantRole.systemScreenAccess(app).anyDisabled)
    }

    @Test fun `voice interaction session keeps unfocused fallback and upgrades when focused window arrives`() {
        var launched: Intent? = null
        val session = ConduitVoiceInteractionSession(app).apply {
            testStore = store
            startOverlay = { launched = it }
            offerScreenContext = { true }
        }
        val flags = VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT
        session.onShow(Bundle(), flags)
        val token = store.current()?.token
        assertNotNull(token); assertEquals(token, launched?.getStringExtra(AssistantActivity.EXTRA_TOKEN))
        assertEquals(4_000L, ConduitVoiceInteractionSession.SESSION_TIMEOUT_MS)

        session.deliverAssistWindow(0, 2, isFocused = false, null, "https://fallback.example/page")
        assertFalse(store.forToken(token)!!.assistDone); assertEquals("https://fallback.example/page", store.forToken(token)!!.screen?.url)
        session.deliverAssistWindow(1, 2, isFocused = true, null, null)
        assertTrue(store.forToken(token)!!.assistDone); assertEquals("https://fallback.example/page", store.forToken(token)!!.screen?.url)

        session.onHandleScreenshot(null)
        assertTrue(store.forToken(token)!!.screenshotDone); assertNull(store.forToken(token)!!.screenshot)

        val session2 = ConduitVoiceInteractionSession(app).apply {
            testStore = store
            startOverlay = {}
            offerScreenContext = { true }
        }
        session2.onShow(Bundle(), flags)
        val token2 = store.current()?.token!!
        session2.onHandleScreenshot(null); assertNull(store.forToken(token2)!!.screenshot)
        session2.onHandleScreenshot(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))
        assertNotNull(store.forToken(token2)!!.screenshot)
    }

    @Test fun `the assistant is told when the wake phrase opened it`() {
        for (woken in listOf(true, false)) {
            var launched: Intent? = null
            ConduitVoiceInteractionSession(app).apply { testStore = store; startOverlay = { launched = it } }
                .onShow(Bundle().apply { if (woken) putBoolean(AssistantActivity.EXTRA_WAKE, true) }, 0)
            assertEquals(if (woken) AssistantActivity.WAKE_KEY else null, launched?.getStringExtra(AssistantActivity.EXTRA_WAKE))
        }
    }

    @Test fun `sendPrompt waits for new chat open then attaches screenshot and wraps screen text`() {
        val sessionGate = CompletableDeferred<ChatIds>()
        val base = FakeConnection()
        val conn = object : ConduitConnection by base { override suspend fun createSession() = sessionGate.await() }
        val chat = ChatViewModel.forNew(conn)
        store.beginSession("tok-send-both", expectAssist = true, expectScreenshot = true)
        store.deliverAssist("tok-send-both", AssistantScreenContext("Browser", "https://example.com", "Order total: $42", false))
        store.deliverScreenshot("tok-send-both", Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888))

        val sentLatch = CountDownLatch(1)
        withReadyActivity("tok-send-both", chat) { activity ->
            activity.sendPrompt("Review my screen", attachScreenText = true, attachScreenshot = true, onSent = { sentLatch.countDown() })
            sessionGate.complete(ChatIds("live-42", "stored-42"))
            awaitUntil { base.sendCalls.isNotEmpty() }
            assertTrue("onSent should fire after staging and open", sentLatch.await(2, TimeUnit.SECONDS))
            assertEquals(1, base.attachImageCalls.size)
            assertEquals("live-42", base.attachImageCalls.single().id); assertEquals("assistant-screenshot.jpg", base.attachImageCalls.single().filename)
            assertEquals(1, base.sendCalls.size); assertEquals("live-42", base.sendCalls.single().first)
            assertEquals("[Screen context — App: Browser | URL: https://example.com]\nOrder total: $42\n\nReview my screen", base.sendCalls.single().second)
            assertEquals(listOf(listOf("/staged/photo.png")), base.sendImages)
        }
    }

    @Test fun `sendPrompt stays strictly opt-in and never attaches context on lock screen`() {
        val conn = FakeConnection()
        val chat = ChatViewModel(conn, ChatIds("live-1", "stored-1"), ioDispatcher = Dispatchers.Unconfined)
        store.beginSession("tok-opt-in", expectAssist = true, expectScreenshot = true)
        store.deliverAssist("tok-opt-in", AssistantScreenContext("Notes", null, "Secret note", false))
        store.deliverScreenshot("tok-opt-in", Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))

        withReadyActivity("tok-opt-in", chat, lockScreen = false) { activity ->
            var sent = false
            activity.sendPrompt("Plain question", attachScreenText = false, attachScreenshot = false, onSent = { sent = true }); idle()
            assertTrue(sent); assertTrue(conn.attachImageCalls.isEmpty()); assertEquals(listOf("live-1" to "Plain question"), conn.sendCalls)
        }
        conn.sendCalls.clear()
        withReadyActivity("tok-opt-in", chat, lockScreen = true) { activity ->
            var sent = false
            activity.sendPrompt("Lock question", attachScreenText = true, attachScreenshot = true, onSent = { sent = true }); idle()
            assertTrue(sent); assertTrue(conn.attachImageCalls.isEmpty()); assertEquals(listOf("live-1" to "Lock question"), conn.sendCalls)
        }
    }

    @Test fun `sendPrompt offline preserves draft deletes staged screenshot and reports error`() {
        val conn = FakeConnection().apply { state.value = SocketState.Closed }
        val chat = ChatViewModel(conn, ChatIds("live-off", "stored-off"), ioDispatcher = Dispatchers.Unconfined)
        store.beginSession("tok-offline", expectAssist = false, expectScreenshot = true)
        store.deliverScreenshot("tok-offline", Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888))

        val errorLatch = CountDownLatch(1); var sentCalled = false
        withReadyActivity("tok-offline", chat) { activity ->
            val beforeFiles = AttachmentStaging.directory(app).listFiles().orEmpty().map { it.name }.toSet()
            activity.sendPrompt("Check this", attachScreenText = false, attachScreenshot = true, onSent = { sentCalled = true }, onError = { errorLatch.countDown() })
            awaitUntil { errorLatch.count == 0L }
            assertTrue(errorLatch.await(2, TimeUnit.SECONDS)); assertFalse(sentCalled)
            assertEquals("Gateway connection is unavailable.", activity.errorMessage)
            assertTrue(conn.attachImageCalls.isEmpty()); assertTrue(conn.sendCalls.isEmpty())
            assertEquals(beforeFiles, AttachmentStaging.directory(app).listFiles().orEmpty().map { it.name }.toSet())
        }
    }

    @Test fun `stageScreenshot downscales large bitmaps into a valid staged jpeg`() {
        val chat = ChatViewModel(FakeConnection(), ChatIds("live-scale", "stored-scale"), ioDispatcher = Dispatchers.Unconfined)
        withReadyActivity("tok-scale", chat) { activity ->
            val big = Bitmap.createBitmap(2400, 1200, Bitmap.Config.ARGB_8888)
            try {
                val staged = activity.stageScreenshot(big)
                assertTrue("Expected Staged, got $staged", staged is StageResult.Staged)
                val attachment = (staged as StageResult.Staged).attachment
                assertEquals("image/jpeg", attachment.mimeType); assertEquals("assistant-screenshot.jpg", attachment.name)
                assertTrue((attachment.byteCount ?: 0L) > 0L)
                AttachmentStaging.delete(attachment)
            } finally { big.recycle() }
        }
    }

    @Test fun `voice interaction session handles out-of-order windows and replaces fallback while screenshot pending`() {
        val session = ConduitVoiceInteractionSession(app).apply {
            testStore = store
            startOverlay = {}
            offerScreenContext = { true }
        }
        val flags = VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT
        session.onShow(Bundle(), flags)
        val token = store.current()!!.token

        // Highest index arrives first, unfocused, with fallback content: must NOT mark assist done.
        session.deliverAssistWindow(index = 1, count = 2, isFocused = false, structure = null, webUri = "https://fallback.example/a")
        assertFalse(store.forToken(token)!!.assistDone)
        assertEquals("https://fallback.example/a", store.forToken(token)!!.screen?.url)

        // Focused window arrives out of order at index 0 with real content: replaces fallback and marks assist done.
        session.deliverAssistWindow(index = 0, count = 2, isFocused = true, structure = null, webUri = "https://focused.example/b")
        assertTrue(store.forToken(token)!!.assistDone)
        assertEquals("https://focused.example/b", store.forToken(token)!!.screen?.url)

        // Later unfocused window cannot overwrite focused content.
        session.deliverAssistWindow(index = 1, count = 2, isFocused = false, structure = null, webUri = "https://late.example/c")
        assertEquals("https://focused.example/b", store.forToken(token)!!.screen?.url)

        // Also verify all-empty out-of-order windows finish only after all expected indices arrive.
        val session2 = ConduitVoiceInteractionSession(app).apply {
            testStore = store
            startOverlay = {}
            offerScreenContext = { true }
        }
        session2.onShow(Bundle(), flags)
        val token2 = store.current()!!.token
        session2.deliverAssistWindow(index = 1, count = 2, isFocused = false, structure = null, webUri = null)
        assertFalse(store.forToken(token2)!!.assistDone)
        session2.deliverAssistWindow(index = 0, count = 2, isFocused = true, structure = null, webUri = null)
        assertTrue(store.forToken(token2)!!.assistDone)
    }

    @Test
    fun `api 28 empty focused onHandleAssist waits for onHandleAssistSecondary content`() {
        val session = ConduitVoiceInteractionSession(app).apply {
            testStore = store
            startOverlay = {}
            offerScreenContext = { true }
            sdkInt = android.os.Build.VERSION_CODES.P
        }
        val flags = VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT
        session.onShow(Bundle(), flags)
        val token = store.current()!!.token

        @Suppress("DEPRECATION")
        session.onHandleAssist(null, null, null)
        assertFalse("Empty pre-Q focused callback must not complete assist early", store.forToken(token)!!.assistDone)

        @Suppress("DEPRECATION")
        session.onHandleAssistSecondary(null, null, null, 1, 2)
        assertTrue(store.forToken(token)!!.assistDone)
    }

    @Test fun `voice interaction session enforces offerScreenContext opt-in at capture boundary`() {
        val session = ConduitVoiceInteractionSession(app).apply {
            testStore = store
            startOverlay = {}
            offerScreenContext = { false }
        }
        val flags = VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT
        session.onShow(Bundle(), flags)
        val token = store.current()!!.token
        assertFalse(store.forToken(token)!!.expectAssist)
        assertFalse(store.forToken(token)!!.expectScreenshot)

        session.deliverAssistWindow(index = 0, count = 1, isFocused = true, structure = null, webUri = "https://secret.example")
        assertNull(store.forToken(token)!!.screen)

        val shot = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        session.onHandleScreenshot(shot)
        assertTrue("Disallowed screenshot must be recycled immediately", shot.isRecycled)
        assertNull(store.forToken(token)!!.screenshot)
    }

    @Test fun `failed one-shot screenshot upload deletes file and never attaches to next plain prompt`() {
        val base = FakeConnection()
        val conn = object : ConduitConnection by base {
            override suspend fun attachImage(id: String, base64: String, filename: String): String? {
                throw IllegalStateException("Upload rejected")
            }
        }
        val chat = ChatViewModel(conn, ChatIds("live-fail", "stored-fail"), ioDispatcher = Dispatchers.Unconfined)
        store.beginSession("tok-upload-fail", expectAssist = false, expectScreenshot = true)
        store.deliverScreenshot("tok-upload-fail", Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888))

        val errorLatch = CountDownLatch(1); var sentCalled = false
        withReadyActivity("tok-upload-fail", chat) { activity ->
            val beforeFiles = AttachmentStaging.directory(app).listFiles().orEmpty().map { it.name }.toSet()
            activity.sendPrompt("First with screenshot", attachScreenText = false, attachScreenshot = true, onSent = { sentCalled = true }, onError = { errorLatch.countDown() })
            awaitUntil { errorLatch.count == 0L }
            assertTrue(errorLatch.await(2, TimeUnit.SECONDS))
            assertFalse(sentCalled)
            assertTrue(chat.attachments.value.isEmpty())
            assertEquals(beforeFiles, AttachmentStaging.directory(app).listFiles().orEmpty().map { it.name }.toSet())
            assertTrue(base.sendCalls.isEmpty())

            // Next plain prompt must send WITHOUT the previously failed screenshot.
            var plainSent = false
            activity.sendPrompt("Plain follow-up", attachScreenText = false, attachScreenshot = false, onSent = { plainSent = true })
            awaitUntil { base.sendCalls.isNotEmpty() }
            assertTrue(plainSent)
            assertEquals(listOf("live-fail" to "Plain follow-up"), base.sendCalls)
            assertEquals(listOf(emptyList<String>()), base.sendImages)
        }
    }

    @Test fun `main composer send restores attachment on upload failure`() {
        val base = FakeConnection()
        val conn = object : ConduitConnection by base {
            override suspend fun attachImage(id: String, base64: String, filename: String): String? {
                throw IllegalStateException("Upload rejected")
            }
        }
        val chat = ChatViewModel(conn, ChatIds("live-main", "stored-main"), ioDispatcher = Dispatchers.Unconfined)
        val png = java.io.ByteArrayOutputStream().also {
            Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 85, it)
        }.toByteArray()
        val staged = AttachmentStaging.stageScreenshot(app, png, "main.png") as StageResult.Staged
        try {
            chat.addAttachment(staged.attachment)
            chat.send("With attachment")
            awaitUntil { chat.state.value.error != null }
            assertEquals(listOf(staged.attachment), chat.attachments.value)
            assertEquals("With attachment", chat.composer.value)
        } finally {
            AttachmentStaging.delete(staged.attachment)
        }
    }

    @Test fun `forNew passes explicit profile to createSession and emits TurnStarted`() {
        val createdProfiles = mutableListOf<String?>()
        val events = mutableListOf<ChatNotificationEvent>()
        val base = FakeConnection()
        val conn = object : ConduitConnection by base {
            override suspend fun createSession(profile: String?): ChatIds {
                createdProfiles += profile
                return ChatIds("live-work", "stored-work")
            }
        }
        val chat = ChatViewModel.forNew(conn, profile = "work", onNotificationEvent = { events += it })
        awaitUntil { chat.resolvedIds.value.live == "live-work" }
        assertEquals(listOf("work"), createdProfiles)
        assertEquals("default", base.savedCredentials()?.profile ?: "default")
        chat.send("Hello work")
        awaitUntil { events.any { it is ChatNotificationEvent.TurnStarted } }
        val started = events.filterIsInstance<ChatNotificationEvent.TurnStarted>().single()
        assertEquals("work", started.profile)
    }

    @Test fun `reconnect after failed initial resume restores awaitOpen and screenshot sending`() {
        var shouldFail = true
        val base = FakeConnection().apply { state.value = SocketState.Closed }
        val conn = object : ConduitConnection by base {
            override suspend fun resume(stored: String, profile: String?, expectedGeneration: Int?): Resumed {
                if (shouldFail) throw IllegalStateException("offline")
                return Resumed(ids = ChatIds("live-bot", "stored-bot"), messages = emptyList(), running = false)
            }
        }
        val chat = ChatViewModel.forStored(conn, "stored-bot", cache = null, profile = "work")
        awaitUntil { !chat.loading.value }
        var initialOpen = true
        kotlinx.coroutines.runBlocking { initialOpen = chat.awaitOpen() }
        assertFalse(initialOpen)
        assertFalse(chat.canSendAttachmentsNow())

        shouldFail = false
        base.state.value = SocketState.Open
        base.reconnected.tryEmit(Unit)
        awaitUntil { chat.canSendAttachmentsNow() }
        var afterReconnect = false
        kotlinx.coroutines.runBlocking { afterReconnect = chat.awaitOpen() }
        assertTrue(afterReconnect)
        assertTrue(chat.canSendAttachmentsNow())
    }

    @Test fun `failed send with failed remote detach blocks next plain prompt until detach succeeds`() {
        var failSend = true
        var failDetach = true
        val base = FakeConnection()
        val conn = object : ConduitConnection by base {
            override suspend fun send(
                id: String,
                text: String,
                images: List<String>,
                submissionId: String?,
                expectedGeneration: Int?,
                profile: String?,
                voiceTurn: Boolean,
                spoken: Boolean,
            ) {
                if (failSend) throw IllegalStateException("send failed")
                base.send(id, text, images, submissionId, expectedGeneration, profile, voiceTurn, spoken)
            }
            override suspend fun detachImage(id: String, path: String) {
                base.detachImage(id, path)
                if (failDetach) throw IllegalStateException("detach failed")
            }
        }
        val chat = ChatViewModel(conn, ChatIds("live-detach", "stored-detach"), ioDispatcher = Dispatchers.Unconfined)
        store.beginSession("tok-detach", expectAssist = false, expectScreenshot = true)
        store.deliverScreenshot("tok-detach", Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888))

        val errorLatch = CountDownLatch(1)
        withReadyActivity("tok-detach", chat) { activity ->
            activity.sendPrompt("Shot", attachScreenText = false, attachScreenshot = true, onSent = {}, onError = { errorLatch.countDown() })
            awaitUntil { errorLatch.count == 0L }
            assertTrue(errorLatch.await(2, TimeUnit.SECONDS))
            assertTrue(activity.errorMessage.orEmpty().contains("paused until it clears"))
            assertEquals(1, base.detachImageCalls.size)
            assertTrue(base.sendCalls.isEmpty())

            // Next plain prompt must be blocked while detach still fails, without leaving a sent row.
            failSend = false
            base.events.tryEmit(StreamEvent.Connection("live-detach", ConnectionActivity("op1", 1, emptyList())))
            awaitUntil { chat.state.value.connections.isNotEmpty() }
            chat.send("Plain blocked")
            awaitUntil { base.detachImageCalls.size == 2 }
            assertTrue(base.sendCalls.isEmpty())
            assertTrue(chat.state.value.messages.none { it.text == "Plain blocked" })

            // Steer and interrupt must also be blocked before calling redirect/interrupt/send.
            chat.steer("Steer blocked")
            awaitUntil { base.detachImageCalls.size == 3 }
            chat.submitInMode("Interrupt blocked", BusyInputMode.Interrupt)
            awaitUntil { base.detachImageCalls.size == 4 }
            assertTrue(base.redirectCalls.isEmpty())
            assertTrue(base.interruptCalls.isEmpty())
            assertTrue("a message that never went out leaves the connect card open", base.connectionAnswers.isEmpty())
            assertTrue(base.sendCalls.isEmpty())

            // Reopening the same chat in a new ChatViewModel keeps the block until remote detach succeeds.
            val reopened = ChatViewModel(conn, ChatIds("live-detach", "stored-detach"), ioDispatcher = Dispatchers.Unconfined)
            reopened.send("Reopened blocked")
            awaitUntil { base.detachImageCalls.size == 5 }
            assertTrue(base.sendCalls.isEmpty())

            // Once remote detach succeeds, the plain prompt can proceed without the image.
            failDetach = false
            reopened.send("Plain allowed")
            awaitUntil { base.sendCalls.isNotEmpty() }
            assertEquals(6, base.detachImageCalls.size)
            assertEquals(listOf("live-detach" to "Plain allowed"), base.sendCalls)
            assertEquals(listOf(emptyList<String>()), base.sendImages)
        }
    }

    @Test fun `missing attachImage path fails instead of sending prompt without screenshot`() {
        val base = FakeConnection().apply { attachImagePath = "  " }
        val chat = ChatViewModel(base, ChatIds("live-nopath", "stored-nopath"), ioDispatcher = Dispatchers.Unconfined)
        store.beginSession("tok-nopath", expectAssist = false, expectScreenshot = true)
        store.deliverScreenshot("tok-nopath", Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888))

        val errorLatch = CountDownLatch(1); var sentCalled = false
        withReadyActivity("tok-nopath", chat) { activity ->
            val beforeFiles = AttachmentStaging.directory(app).listFiles().orEmpty().map { it.name }.toSet()
            activity.sendPrompt("Describe screen", attachScreenText = false, attachScreenshot = true, onSent = { sentCalled = true }, onError = { errorLatch.countDown() })
            awaitUntil { errorLatch.count == 0L }
            assertTrue(errorLatch.await(2, TimeUnit.SECONDS))
            assertFalse(sentCalled)
            assertTrue(base.sendCalls.isEmpty())
            assertTrue(activity.errorMessage.orEmpty().contains("didn't return an image path"))
            assertEquals(beforeFiles, AttachmentStaging.directory(app).listFiles().orEmpty().map { it.name }.toSet())
        }
    }

    @Test fun `destroying activity while awaiting open deletes staged screenshot file`() {
        val sessionGate = CompletableDeferred<ChatIds>()
        val base = FakeConnection()
        val conn = object : ConduitConnection by base { override suspend fun createSession() = sessionGate.await() }
        val chat = ChatViewModel.forNew(conn)
        store.beginSession("tok-cancel-stage", expectAssist = false, expectScreenshot = true)
        store.deliverScreenshot("tok-cancel-stage", Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888))

        val intent = Intent(app, AssistantActivity::class.java).setAction(Intent.ACTION_ASSIST).putExtra(AssistantActivity.EXTRA_TOKEN, "tok-cancel-stage")
        val controller = Robolectric.buildActivity(AssistantActivity::class.java, intent).setup()
        idle()
        val activity = controller.get().apply { session = AssistantSession(chat, "default"); loadingConversation = false }
        val beforeFiles = AttachmentStaging.directory(app).listFiles().orEmpty().map { it.name }.toSet()
        activity.sendPrompt("Wait and cancel", attachScreenText = false, attachScreenshot = true, onSent = {})
        awaitUntil { AttachmentStaging.directory(app).listFiles().orEmpty().map { it.name }.toSet().size > beforeFiles.size }

        controller.pause().stop().destroy()
        idle()
        assertEquals(beforeFiles, AttachmentStaging.directory(app).listFiles().orEmpty().map { it.name }.toSet())
        sessionGate.cancel()
    }

    @Test fun `overlapping voice interaction session reuse disables context and recycles stale screenshot`() {
        val session = ConduitVoiceInteractionSession(app).apply {
            testStore = store
            startOverlay = {}
            offerScreenContext = { true }
        }
        val flags = VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT
        session.onShow(Bundle(), flags)
        val firstToken = store.current()!!.token
        assertTrue(store.forToken(firstToken)!!.expectAssist)

        // Second onShow arrives before first invocation delivered callbacks.
        session.onShow(Bundle(), flags)
        val secondToken = store.current()!!.token
        assertNotEquals(firstToken, secondToken)
        assertFalse(store.forToken(secondToken)!!.expectAssist)
        assertFalse(store.forToken(secondToken)!!.expectScreenshot)

        session.deliverAssistWindow(0, 1, isFocused = true, null, "https://stale.example/secret")
        assertNull(store.forToken(secondToken)!!.screen)
        val staleShot = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        session.onHandleScreenshot(staleShot)
        assertTrue(staleShot.isRecycled)
        assertNull(store.forToken(secondToken)!!.screenshot)
    }
}
