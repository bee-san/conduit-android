package app.conduit.android.launch

import app.conduit.android.data.Attachment
import app.conduit.android.data.AttachmentKind
import app.conduit.android.data.AttachmentStaging
import app.conduit.android.data.BusyInputMode
import app.conduit.android.data.ChatIds
import app.conduit.android.data.StageResult
import app.conduit.android.net.SocketState
import app.conduit.android.proto.BotProfile
import app.conduit.android.proto.SessionSummary
import app.conduit.android.ui.ChatViewModel
import app.conduit.android.ui.FakeConnection
import app.conduit.android.voice.live.GeminiLiveInstructions
import app.conduit.android.voice.live.GeminiLiveProtocol
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class ScreenQuestionPolicyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val mainDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun stagedAttachment(name: String): Pair<Attachment, File> {
        val file = tempFolder.newFile(name)
        file.writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3))
        val attachment = Attachment(
            id = "id-$name",
            name = name,
            uri = java.net.URI("file", "", file.absolutePath, null).toASCIIString(),
            mimeType = "image/png",
            kind = AttachmentKind.Image,
            byteCount = file.length(),
        )
        return attachment to file
    }

    // --- ScreenQuestionPolicy ---

    @Test
    fun continuesOpenChatHonorsFiveMinuteWindow() {
        val leftAt = 100_000L
        assertTrue(
            ScreenQuestionPolicy.continuesOpenChat(
                lastLeftForegroundAtMs = leftAt,
                enqueuedAtMs = leftAt + ScreenQuestionPolicy.RECENT_CHAT_WINDOW_MS,
                hasOpenChat = true,
            ),
        )
        assertFalse(
            ScreenQuestionPolicy.continuesOpenChat(
                lastLeftForegroundAtMs = leftAt,
                enqueuedAtMs = leftAt + ScreenQuestionPolicy.RECENT_CHAT_WINDOW_MS + 1L,
                hasOpenChat = true,
            ),
        )
        assertFalse(
            ScreenQuestionPolicy.continuesOpenChat(
                lastLeftForegroundAtMs = leftAt,
                enqueuedAtMs = leftAt + 1_000L,
                hasOpenChat = false,
            ),
        )
        assertFalse(
            ScreenQuestionPolicy.continuesOpenChat(
                lastLeftForegroundAtMs = null,
                enqueuedAtMs = leftAt + 1_000L,
                hasOpenChat = true,
            ),
        )
    }

    @Test
    fun wasOnScreenRequiresFiveSecondGrace() {
        val activeSince = 50_000L
        assertFalse(ScreenQuestionPolicy.wasOnScreen(activeSince, activeSince + 4_999L))
        assertTrue(ScreenQuestionPolicy.wasOnScreen(activeSince, activeSince + 5_000L))
        assertTrue(ScreenQuestionPolicy.wasOnScreen(activeSince, activeSince + 30_000L))
        assertFalse(ScreenQuestionPolicy.wasOnScreen(null, activeSince + 30_000L))
    }

    @Test
    fun shouldContinueOpenChatFollowsVoiceProfileAndNewChatRules() {
        val (att, _) = stagedAttachment("policy.png")
        val reqNew = ScreenQuestionRequest(att, enqueuedAtMs = 200_000L, startsNewChat = true)
        assertFalse(
            ScreenQuestionPolicy.shouldContinueOpenChat(
                request = reqNew,
                hasOpenChat = true,
                switchedProfile = false,
                resumingParked = false,
                voiceActive = false,
                activeSinceMs = 100_000L,
                leftForegroundAtMs = 199_000L,
            ),
        )
        // Running voice call keeps the screenshot in its chat even when startsNewChat is set.
        assertTrue(
            ScreenQuestionPolicy.shouldContinueOpenChat(
                request = reqNew,
                hasOpenChat = true,
                switchedProfile = false,
                resumingParked = false,
                voiceActive = true,
                activeSinceMs = null,
                leftForegroundAtMs = null,
            ),
        )
        // Profile switch always opens a fresh chat.
        assertFalse(
            ScreenQuestionPolicy.shouldContinueOpenChat(
                request = ScreenQuestionRequest(att, enqueuedAtMs = 200_000L),
                hasOpenChat = true,
                switchedProfile = true,
                resumingParked = false,
                voiceActive = false,
                activeSinceMs = 100_000L,
                leftForegroundAtMs = 199_000L,
            ),
        )
    }

    /** A screenshot attached after a reconnect must not cost the words waiting in that chat's composer. */
    @Test
    fun aQuestionJoinsAnUnsentDraftInsteadOfReplacingIt() {
        assertEquals("What is this?", ScreenQuestionPolicy.besideDraft("", "What is this?"))
        assertEquals("What is this?", ScreenQuestionPolicy.besideDraft(" \n", "What is this?"))
        assertEquals("Half a thought\n\nWhat is this?", ScreenQuestionPolicy.besideDraft("Half a thought\n", "What is this?"))
        assertEquals("What is this?", ScreenQuestionPolicy.besideDraft("What is this?", "What is this?"))
    }

    @Test
    fun untrustedExternalNeverAutoSendsOrAutoOpensMic() {
        val (att, _) = stagedAttachment("external.png")
        val untrustedWithQuestion = ScreenQuestionRequest(
            attachment = att,
            question = "What error is this?",
            startWith = ScreenQuestionStart.VOICE,
            enqueuedAtMs = 1_000L,
            untrustedExternal = true,
        )
        assertFalse(
            ScreenQuestionPolicy.shouldAutoSendQuestion(
                request = untrustedWithQuestion,
                resumingParked = false,
                chatBusy = false,
                isSlashCommand = false,
            ),
        )
        val untrustedVoice = ScreenQuestionRequest(
            attachment = att,
            question = null,
            startWith = ScreenQuestionStart.VOICE,
            enqueuedAtMs = 1_000L,
            untrustedExternal = true,
        )
        assertFalse(
            ScreenQuestionPolicy.shouldStartVoice(
                request = untrustedVoice,
                resumingParked = false,
                chatBusy = false,
                voiceActive = false,
                hasActiveCall = false,
            ),
        )

        val trustedWithQuestion = untrustedWithQuestion.copy(untrustedExternal = false)
        assertTrue(
            ScreenQuestionPolicy.shouldAutoSendQuestion(
                request = trustedWithQuestion,
                resumingParked = false,
                chatBusy = false,
                isSlashCommand = false,
            ),
        )
        assertFalse(
            ScreenQuestionPolicy.shouldAutoSendQuestion(
                request = trustedWithQuestion,
                resumingParked = true,
                chatBusy = false,
                isSlashCommand = false,
            ),
        )
        assertFalse(
            ScreenQuestionPolicy.shouldAutoSendQuestion(
                request = trustedWithQuestion,
                resumingParked = false,
                chatBusy = true,
                isSlashCommand = false,
            ),
        )
        assertFalse(
            ScreenQuestionPolicy.shouldAutoSendQuestion(
                request = trustedWithQuestion,
                resumingParked = false,
                chatBusy = false,
                isSlashCommand = true,
            ),
        )

        val trustedVoice = untrustedVoice.copy(untrustedExternal = false)
        assertTrue(
            ScreenQuestionPolicy.shouldStartVoice(
                request = trustedVoice,
                resumingParked = false,
                chatBusy = false,
                voiceActive = false,
                hasActiveCall = false,
            ),
        )
        assertFalse(
            ScreenQuestionPolicy.shouldStartVoice(
                request = trustedVoice.copy(startWith = ScreenQuestionStart.KEYBOARD),
                resumingParked = false,
                chatBusy = false,
                voiceActive = false,
                hasActiveCall = false,
            ),
        )
        assertFalse(
            ScreenQuestionPolicy.shouldStartVoice(
                request = trustedVoice,
                resumingParked = false,
                chatBusy = false,
                voiceActive = false,
                hasActiveCall = true,
            ),
        )
    }

    // --- ScreenQuestionStore ---

    @Test
    fun maxFourEvictionDeletesOldestStagedFile() {
        val store = ScreenQuestionStore()
        val files = (1..5).map { i ->
            val (att, file) = stagedAttachment("shot-$i.png")
            store.setPending(att, sessionId = "s$i", dashboardId = "dash-1")
            file
        }
        assertEquals(4, store.pendingScreenshots.value.size)
        assertNull(store.pendingFor("s1", "dash-1"))
        assertFalse("Oldest evicted screenshot file must be deleted", files[0].exists())
        for (i in 1..4) {
            assertNotNull(store.pendingFor("s${i + 1}", "dash-1"))
            assertTrue(files[i].exists())
        }
    }

    @Test
    fun sameSessionReplacementDeletesPriorFile() {
        val store = ScreenQuestionStore()
        val (first, firstFile) = stagedAttachment("first.png")
        val (second, secondFile) = stagedAttachment("second.png")

        store.setPending(first, sessionId = "s1", dashboardId = "dash-1")
        store.setPending(second, sessionId = "s1", dashboardId = "dash-1")

        assertEquals(1, store.pendingScreenshots.value.size)
        assertEquals(second, store.pendingFor("s1", "dash-1")?.attachment)
        assertFalse(firstFile.exists())
        assertTrue(secondFile.exists())
    }

    @Test
    fun dashboardIsolationPreventsCrossDashboardLeak() {
        val store = ScreenQuestionStore()
        val (attA, fileA) = stagedAttachment("dashA.png")
        store.setPending(attA, sessionId = "shared-id", dashboardId = "dash-A")

        assertNotNull(store.pendingFor("shared-id", "dash-A"))
        assertNull(store.pendingFor("shared-id", "dash-B"))
        assertNull(store.takePendingEntry("shared-id", "dash-B"))
        assertTrue(fileA.exists())

        val (parkedAtt, _) = stagedAttachment("parkedA.png")
        store.park(ScreenQuestionRequest(parkedAtt, enqueuedAtMs = 1_000L), dashboardId = "dash-A")
        assertNull(store.takeParked("dash-B"))
        assertNotNull(store.takeParked("dash-A"))
    }

    @Test
    fun takeAndRestorePendingRollbackAndNewerScreenshotWins() {
        val store = ScreenQuestionStore()
        val (first, firstFile) = stagedAttachment("orig.png")
        store.setPending(first, sessionId = "s1", dashboardId = "dash-1")

        val taken = store.takePendingEntry("s1", "dash-1")
        assertNotNull(taken)
        assertNull(store.pendingFor("s1", "dash-1"))
        assertTrue("takePendingEntry must preserve file for upload/preview", firstFile.exists())

        // Rollback when no newer screenshot arrived
        store.restorePending(taken!!)
        assertEquals(first, store.pendingFor("s1", "dash-1")?.attachment)
        assertTrue(firstFile.exists())

        // Rollback when a newer screenshot landed meanwhile: newer wins, stale file deleted
        val takenAgain = store.takePendingEntry("s1", "dash-1")!!
        val (newer, newerFile) = stagedAttachment("newer.png")
        store.setPending(newer, sessionId = "s1", dashboardId = "dash-1")
        store.restorePending(takenAgain)

        assertEquals(newer, store.pendingFor("s1", "dash-1")?.attachment)
        assertFalse(firstFile.exists())
        assertTrue(newerFile.exists())
    }

    @Test
    fun parkNewestWinsAndDiscardAllCleansEveryStagedFile() {
        val store = ScreenQuestionStore(nowMs = { 10_000L })

        val (oldPark, oldParkFile) = stagedAttachment("old-park.png")
        val (newPark, newParkFile) = stagedAttachment("new-park.png")
        val (pendingAtt, pendingFile) = stagedAttachment("pending.png")
        val (incomingAtt, incomingFile) = stagedAttachment("incoming.png")

        store.park(ScreenQuestionRequest(oldPark, enqueuedAtMs = 1_000L), dashboardId = "dash-1")
        store.park(ScreenQuestionRequest(newPark, enqueuedAtMs = 2_000L), dashboardId = "dash-1")
        assertFalse(oldParkFile.exists())
        assertEquals(newPark, store.parked.value?.request?.attachment)

        // Outdated park attempt is dropped and its file deleted.
        val (stalePark, staleParkFile) = stagedAttachment("stale-park.png")
        store.park(ScreenQuestionRequest(stalePark, enqueuedAtMs = 1_500L), dashboardId = "dash-1")
        assertFalse(staleParkFile.exists())
        assertEquals(newPark, store.parked.value?.request?.attachment)

        store.setPending(pendingAtt, sessionId = "s1", dashboardId = "dash-1")
        store.enqueue(ScreenQuestionRequest(incomingAtt, enqueuedAtMs = 3_000L))

        store.discardAll()
        assertTrue(store.pendingScreenshots.value.isEmpty())
        assertNull(store.parked.value)
        assertNull(store.incoming.value)
        assertFalse(newParkFile.exists())
        assertFalse(pendingFile.exists())
        assertFalse(incomingFile.exists())

    }

    @Test
    fun screenshotHeldUpPastTheLaunchWindowIsKeptAndOnlyLosesVoiceAndAutoSend() {
        val (attachment, file) = stagedAttachment("late.png")
        val request = ScreenQuestionRequest(attachment, question = "What is this?", enqueuedAtMs = 10_000L)
        val store = ScreenQuestionStore(nowMs = { 10_000L + 10 * 60_000L })
        store.enqueue(request)

        assertEquals(request, store.takeIncoming())
        assertTrue(file.exists())
        assertNull("Taken once", store.takeIncoming())

        assertFalse(ScreenQuestionPolicy.isLate(request, 10_000L + ScreenQuestionPolicy.LAUNCH_WINDOW_MS - 1))
        val late = ScreenQuestionPolicy.isLate(request, 10_000L + ScreenQuestionPolicy.LAUNCH_WINDOW_MS)
        assertTrue(late)
        assertFalse(ScreenQuestionPolicy.shouldAutoSendQuestion(request, resumingParked = late, chatBusy = false, isSlashCommand = false))
        assertFalse(ScreenQuestionPolicy.shouldStartVoice(request.copy(question = null), late, chatBusy = false, voiceActive = false, hasActiveCall = false))
    }

    @Test
    fun foregroundTrackingRecordsResumedAndStoppedTimestamps() {
        var now = 1_000L
        val store = ScreenQuestionStore(nowMs = { now })
        store.noteResumed()
        assertTrue(store.isForeground)
        assertEquals(1_000L, store.activeSinceMs)

        now = 4_000L
        store.noteResumed()
        assertEquals("Repeated resume without stop keeps initial activeSinceMs", 1_000L, store.activeSinceMs)

        now = 9_000L
        store.noteStopped()
        assertFalse(store.isForeground)
        assertNull(store.activeSinceMs)
        assertEquals(9_000L, store.leftForegroundAtMs)
    }

    // --- AttachmentStaging.stageScreenshot ---

    @Test
    fun stageScreenshotPreservesPngLosslesslyAndRejectsNonImagesAndOversized() {
        val dir = tempFolder.newFolder("staging")
        val pngBytes = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
        )
        val result = AttachmentStaging.stageScreenshotToDir(dir, pngBytes, filename = "Screen 12.30")
        assertTrue(result is StageResult.Staged)
        val staged = (result as StageResult.Staged).attachment
        assertEquals("image/png", staged.mimeType)
        assertEquals(AttachmentKind.Image, staged.kind)
        assertTrue(staged.name.endsWith(".png"))
        val stagedFile = AttachmentStaging.fileOf(staged)
        assertNotNull(stagedFile)
        assertArrayEquals(pngBytes, stagedFile!!.readBytes())

        // Non-image rejected
        val htmlResult = AttachmentStaging.stageScreenshotToDir(dir, "<html>nope</html>".toByteArray())
        assertTrue(htmlResult is StageResult.Failed)

        // Empty rejected
        val emptyResult = AttachmentStaging.stageScreenshotToDir(dir, ByteArray(0))
        assertTrue(emptyResult is StageResult.Failed)

        // Oversized rejected before write
        val oversized = ByteArray(8 * 1024 * 1024 + 1)
        pngBytes.copyInto(oversized)
        val tooLarge = AttachmentStaging.stageScreenshotToDir(dir, oversized, limitMegabytes = 8)
        assertTrue(tooLarge is StageResult.TooLarge)

        // File staging overload preserves PNG losslessly too
        val sourceFile = tempFolder.newFile("capture.png").apply { writeBytes(pngBytes) }
        val fileResult = AttachmentStaging.stageScreenshotFileToDir(dir, sourceFile)
        assertTrue(fileResult is StageResult.Staged)
        assertEquals("image/png", (fileResult as StageResult.Staged).attachment.mimeType)

        // Slash-containing dotless filename strips directory path cleanly
        val pathResult = AttachmentStaging.stageScreenshotToDir(dir, pngBytes, filename = "/storage/emulated/0/Capture")
        assertTrue(pathResult is StageResult.Staged)
        assertEquals("Capture.png", (pathResult as StageResult.Staged).attachment.name)

        // JPEG, GIF, and WebP magic bytes are accepted cleanly
        val jpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val gifBytes = "GIF89a1234".toByteArray()
        val webpBytes = "RIFF1234WEBP".toByteArray()
        assertEquals("image/jpeg", (AttachmentStaging.stageScreenshotToDir(dir, jpegBytes) as StageResult.Staged).attachment.mimeType)
        assertEquals("image/gif", (AttachmentStaging.stageScreenshotToDir(dir, gifBytes) as StageResult.Staged).attachment.mimeType)
        assertEquals("image/webp", (AttachmentStaging.stageScreenshotToDir(dir, webpBytes) as StageResult.Staged).attachment.mimeType)

        // Failed / TooLarge staging leaves zero leaked files behind in a clean directory
        val cleanDir = tempFolder.newFolder("clean-staging")
        assertTrue(AttachmentStaging.stageScreenshotToDir(cleanDir, "not an image".toByteArray()) is StageResult.Failed)
        assertTrue(AttachmentStaging.stageScreenshotToDir(cleanDir, oversized, limitMegabytes = 8) is StageResult.TooLarge)
        assertEquals(0, cleanDir.listFiles().orEmpty().size)
    }

    @Test
    fun handoffSessionIsolationAndLastUsedRecording() {
        var now = 42_000L
        val store = ScreenQuestionStore(nowMs = { now })
        assertNull(store.lastUsedAt())
        store.recordUse()
        assertEquals(42_000L, store.lastUsedAt())
        assertEquals(42_000L, store.lastUsedAtMs.value)

        store.requestHandoff(ScreenQuestionChatHandoff(sessionId = "s-target", prefillText = "Hello", focusComposer = true))
        assertNull("Mismatched chat must not steal another chat's handoff", store.takeHandoff(listOf("s-other")))
        val taken = store.takeHandoff(listOf("s-target"))
        assertEquals("Hello", taken?.prefillText)
        assertNull(store.takeHandoff(listOf("s-target")))
    }

    @Test
    fun settleInterruptedRouteDeletesOnSignOutDashboardSwitchAndOutdatedOtherwiseParks() {
        val store = ScreenQuestionStore()

        // 1. Sign-out cancellation after discardAll() resets newestRequestAtMs: must delete file, not leak.
        val (signOutAtt, signOutFile) = stagedAttachment("signout-cancel.png")
        val signOutReq = ScreenQuestionRequest(signOutAtt, enqueuedAtMs = 1_000L, dashboardId = "dash-A")
        store.enqueue(signOutReq)
        val takenSignOut = store.takeIncoming()!!
        store.discardAll()
        assertFalse(store.isOutdated(takenSignOut))
        store.settleInterruptedRoute(
            request = takenSignOut,
            profile = null,
            expectedDashboardId = "dash-A",
            currentDashboardId = "dash-A",
            signedIn = false,
        )
        assertFalse("Signed-out cancelled screenshot must be deleted", signOutFile.exists())
        assertNull(store.parked.value)

        // 2. Dashboard switch mid-route: must delete file and never park under the new dashboard.
        val (switchAtt, switchFile) = stagedAttachment("switch-cancel.png")
        val switchReq = ScreenQuestionRequest(switchAtt, enqueuedAtMs = 2_000L, dashboardId = "dash-A")
        store.enqueue(switchReq)
        val takenSwitch = store.takeIncoming()!!
        store.settleInterruptedRoute(
            request = takenSwitch,
            profile = null,
            expectedDashboardId = "dash-A",
            currentDashboardId = "dash-B",
            signedIn = true,
        )
        assertFalse("Cross-dashboard cancelled screenshot must be deleted", switchFile.exists())
        assertNull(store.parked.value)

        // 3. Outdated request: must delete file and leave newer state untouched.
        val (olderAtt, olderFile) = stagedAttachment("older-cancel.png")
        val (newerAtt, newerFile) = stagedAttachment("newer-active.png")
        val olderReq = ScreenQuestionRequest(olderAtt, enqueuedAtMs = 3_000L, dashboardId = "dash-A")
        val newerReq = ScreenQuestionRequest(newerAtt, enqueuedAtMs = 4_000L, dashboardId = "dash-A")
        store.enqueue(olderReq)
        val takenOlder = store.takeIncoming()!!
        store.enqueue(newerReq)
        store.settleInterruptedRoute(
            request = takenOlder,
            profile = null,
            expectedDashboardId = "dash-A",
            currentDashboardId = "dash-A",
            signedIn = true,
        )
        assertFalse(olderFile.exists())
        assertTrue(newerFile.exists())
        assertNull(store.parked.value)

        // 4. Still signed in on same dashboard and not outdated: re-parks cleanly.
        val takenNewer = store.takeIncoming()!!
        store.settleInterruptedRoute(
            request = takenNewer,
            profile = "work",
            expectedDashboardId = "dash-A",
            currentDashboardId = "dash-A",
            signedIn = true,
        )
        assertTrue(newerFile.exists())
        assertEquals(newerAtt, store.parked.value?.request?.attachment)
        assertEquals("dash-A", store.parked.value?.dashboardId)
        assertEquals("work", store.parked.value?.profile)
    }

    // --- GeminiLiveInstructions ---

    @Test
    fun liveInstructionsCarryPendingScreenshotDelegationBeforeLanguageRule() {
        val withScreenshot = GeminiLiveInstructions.instructions(
            languageName = "English",
            hasPendingScreenshot = true,
        )
        assertTrue(withScreenshot.contains("shared a screenshot"))
        assertTrue(withScreenshot.contains("ask_thread"))
        assertTrue(withScreenshot.trimEnd().endsWith("put what they say into the call's language."))

        val withPhoto = GeminiLiveInstructions.instructions(
            pendingPictureKind = SharedPictureKind.PHOTO,
        )
        assertTrue(withPhoto.contains("took a photo"))
        assertTrue(withPhoto.contains("ask_thread"))

        val withoutPicture = GeminiLiveInstructions.instructions()
        assertFalse(withoutPicture.contains("shared a screenshot"))
        assertFalse(withoutPicture.contains("took a photo"))

        // Quiet mid-call context notes must keep turnComplete = false so the model never replies unsolicited.
        val note = GeminiLiveProtocol.contextNoteMessage(GeminiLiveInstructions.pendingPictureNotice(SharedPictureKind.SCREENSHOT))
        assertEquals(false, note["clientContent"]?.jsonObject?.get("turnComplete")?.jsonPrimitive?.booleanOrNull)
    }

    // --- ChatViewModel bridge ---

    @Test
    fun chatViewModelSendTakesAndRestoresPendingScreenshotAndMovesToNewChat() = runTest(mainDispatcher) {
        val conn = FakeConnection()
        val store = ScreenQuestionStore()
        val (att, _) = stagedAttachment("chat-shot.png")
        store.setPending(att, sessionId = "s-1", dashboardId = "dash-1")

        val vm = ChatViewModel(
            connection = conn,
            ids = ChatIds(live = "live-1", stored = "s-1"),
            ioDispatcher = mainDispatcher,
            screenQuestions = store,
            dashboardIdProvider = { "dash-1" },
        )

        // Slash command leaves pending screenshot waiting.
        vm.send("/help")
        advanceUntilIdle()
        assertNotNull(store.pendingFor("s-1", "dash-1"))

        // Offline send failure restores pending screenshot cleanly across send, queue, steer, and interrupt.
        conn.state.value = SocketState.Closed
        vm.send("What is on my screen?")
        advanceUntilIdle()
        assertEquals(att, store.pendingFor("s-1", "dash-1")?.attachment)

        vm.queue("Queued question")
        advanceUntilIdle()
        assertEquals(att, store.pendingFor("s-1", "dash-1")?.attachment)

        vm.steer("Steered question")
        advanceUntilIdle()
        assertEquals(att, store.pendingFor("s-1", "dash-1")?.attachment)

        vm.submitInMode("Interrupt question", BusyInputMode.Interrupt)
        advanceUntilIdle()
        assertEquals(att, store.pendingFor("s-1", "dash-1")?.attachment)

        // Moving to new chat when createSession fails restores screenshot and reports error.
        conn.state.value = SocketState.Open
        conn.createSessionError = IllegalStateException("boom")
        vm.onComposerChange("Draft question")
        val failedMove = vm.moveComposerScreenshotToNewChat("Draft question")
        assertFalse(failedMove)
        assertEquals(att, store.pendingFor("s-1", "dash-1")?.attachment)
        assertEquals("Draft question", vm.composer.value)
        assertTrue(vm.state.value.error.orEmpty().contains("still in this one"))

        // Moving to new chat on success transfers screenshot and queues draft handoff.
        conn.createSessionError = null
        conn.createSessionResult = ChatIds(live = "live-2", stored = "s-2")
        var openedId: String? = null
        val moved = vm.moveComposerScreenshotToNewChat("Draft question") { openedId = it }
        assertTrue(moved)
        assertEquals("s-2", openedId)
        assertNull(store.pendingFor("s-1", "dash-1"))
        assertEquals(att, store.pendingFor("s-2", "dash-1")?.attachment)
        assertEquals("", vm.composer.value)
        val handoff = store.takeHandoff(listOf("s-2"))
        assertEquals("Draft question", handoff?.prefillText)
        assertTrue(handoff?.focusComposer == true)
    }

    // --- #241 GET_THING thingName fallback ---

    @Test
    fun getThingNameFallbackMatchesUniqueTitleOrBotAndFailsClosedOnAmbiguity() {
        val ctx = ChatIndexContext("11111111-2222-3333-4444-555555555555", "Home", "default")
        val entries = ChatIndex.build(
            context = ctx,
            sessions = listOf(
                SessionSummary(id = "s-deploy", title = "Deploy Checklist", preview = null, updatedAt = null, profile = "default", archived = false),
                SessionSummary(id = "s-notes-1", title = "Weekly Notes", preview = null, updatedAt = null, profile = "default", archived = false),
                SessionSummary(id = "s-notes-2", title = "Project Notes", preview = null, updatedAt = null, profile = "default", archived = false),
            ),
            bots = listOf(
                BotProfile(name = "atlas", displayName = "Atlas Researcher"),
            ),
        )

        assertEquals("s-deploy", ChatIndex.matchThingName("  deploy   checklist ", entries)?.sessionId)
        assertEquals("s-deploy", ChatIndex.matchThingName("Checklist", entries)?.sessionId)
        assertEquals("atlas", ChatIndex.matchThingName("atlas", entries)?.profile)
        assertNull("Ambiguous substring match must fail closed", ChatIndex.matchThingName("Notes", entries))
        assertNull(ChatIndex.matchThingName("   ", entries))

        ThingLookupBus.consume()
        ThingLookupBus.set("  Deploy Checklist  ")
        assertEquals("Deploy Checklist", ThingLookupBus.pending.value)
        ThingLookupBus.consume()
        assertNull(ThingLookupBus.pending.value)
    }
}
