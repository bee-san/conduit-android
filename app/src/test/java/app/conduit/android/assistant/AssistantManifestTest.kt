package app.conduit.android.assistant

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.pm.PackageManager.ResolveInfoFlags
import android.content.pm.ServiceInfo
import android.service.voice.VoiceInteractionService
import android.speech.RecognitionService
import app.conduit.android.MainActivity
import app.conduit.android.R
import app.conduit.android.voice.ReplyMediaService
import app.conduit.android.voice.wake.LockedWakeService
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AssistantManifestTest {
    private val app get() = RuntimeEnvironment.getApplication()

    private fun parseXml(resId: Int): Pair<String, (String) -> String?> {
        val p = app.resources.getXml(resId)
        val values = mutableMapOf<String, String>()
        while (p.eventType != XmlPullParser.END_DOCUMENT) {
            if (p.eventType == XmlPullParser.START_TAG) {
                for (i in 0 until p.attributeCount) p.getAttributeValue(i)?.let { values[p.getAttributeName(i)] = it }
                return p.name to { name -> values[name] ?: values["android:$name"] }
            }
            p.next()
        }
        return "" to { null }
    }

    private fun serviceInfo(name: String) = app.packageManager.getServiceInfo(ComponentName(app.packageName, name), PackageManager.GET_META_DATA)
    private fun hasService(intent: Intent, name: String) = app.packageManager.queryIntentServices(intent.setPackage(app.packageName), ResolveInfoFlags.of(0)).any { it.serviceInfo?.name == name }
    private fun resolveActivity(action: String): ActivityInfo? = app.packageManager.resolveActivity(Intent(action).setPackage(app.packageName), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.takeIf { it.name == AssistantActivity::class.java.name }

    @Test fun `voice interaction service is permission gated and points at valid metadata`() {
        assertTrue(hasService(Intent(VoiceInteractionService.SERVICE_INTERFACE), ConduitVoiceInteractionService::class.java.name))
        val info = serviceInfo(ConduitVoiceInteractionService::class.java.name)
        assertTrue(info.exported); assertEquals("android.permission.BIND_VOICE_INTERACTION", info.permission)
        assertEquals(R.xml.voice_interaction_service, info.metaData.getInt("android.voice_interaction")); assertEquals(app.packageName, info.processName)

        val (root, attr) = parseXml(R.xml.voice_interaction_service)
        assertEquals("voice-interaction-service", root)
        val sessionSvc = attr("sessionService"); val recSvc = attr("recognitionService")
        assertEquals(ConduitVoiceInteractionSessionService::class.java.name, sessionSvc)
        assertEquals(ConduitRecognitionService::class.java.name, recSvc)
        assertEquals(MainActivity::class.java.name, attr("settingsActivity"))
        assertEquals("true", attr("supportsAssist")); assertEquals("true", attr("supportsLaunchVoiceAssistFromKeyguard")); assertEquals("false", attr("supportsLocalInteraction"))
        assertFalse(sessionSvc!!.contains(".debug.")); assertFalse(recSvc!!.contains(".debug."))
        assertNotNull(Class.forName(sessionSvc)); assertNotNull(Class.forName(recSvc))
    }

    @Test fun `session service and recognition proxy are registered in the single app process`() {
        val session = serviceInfo(ConduitVoiceInteractionSessionService::class.java.name)
        assertTrue(session.exported); assertEquals("android.permission.BIND_VOICE_INTERACTION", session.permission); assertEquals(app.packageName, session.processName)

        assertTrue(hasService(Intent(RecognitionService.SERVICE_INTERFACE).addCategory(Intent.CATEGORY_DEFAULT), ConduitRecognitionService::class.java.name))
        val rec = serviceInfo(ConduitRecognitionService::class.java.name)
        assertTrue(rec.exported); assertNull(rec.permission)
        assertEquals(R.xml.recognition_service, rec.metaData.getInt(RecognitionService.SERVICE_META_DATA)); assertEquals(app.packageName, rec.processName)

        val (root, attr) = parseXml(R.xml.recognition_service)
        assertEquals("recognition-service", root); assertEquals(MainActivity::class.java.name, attr("settingsActivity"))
    }

    @Test fun `the media controls service is private and only for playback`() {
        val info = serviceInfo(ReplyMediaService::class.java.name)
        assertFalse(info.exported); assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, info.foregroundServiceType)
    }

    @Test fun `the bubble's microphone service is private and only for the microphone`() {
        val info = serviceInfo(BubbleMicrophoneService::class.java.name)
        assertFalse(info.exported); assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE, info.foregroundServiceType)
    }

    @Test fun `the service for the wake phrase on a locked phone is private and only for the microphone`() {
        val info = serviceInfo(LockedWakeService::class.java.name)
        assertFalse(info.exported); assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE, info.foregroundServiceType)
    }

    @Test fun `assistant activity is translucent exported and excluded from recents`() {
        val resolved = resolveActivity(Intent.ACTION_ASSIST)
        assertNotNull("AssistantActivity must handle ACTION_ASSIST", resolved); assertTrue(resolved!!.exported)
        assertEquals(R.style.Theme_Conduit_AssistantOverlay, resolved.theme); assertEquals(ActivityInfo.LAUNCH_SINGLE_TASK, resolved.launchMode)
        assertTrue(resolved.flags and ActivityInfo.FLAG_EXCLUDE_FROM_RECENTS != 0)
        assertTrue(resolved.flags and ActivityInfo.FLAG_AUTO_REMOVE_FROM_RECENTS != 0)
        // A fold, a rotation or dark mode mustn't rebuild it, which would end the reply it holds.
        val kept = ActivityInfo.CONFIG_ORIENTATION or ActivityInfo.CONFIG_SCREEN_SIZE or ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE or
            ActivityInfo.CONFIG_SCREEN_LAYOUT or ActivityInfo.CONFIG_DENSITY or ActivityInfo.CONFIG_UI_MODE
        assertEquals(kept, resolved.configChanges and kept)
        assertNotNull(resolveActivity(Intent.ACTION_VOICE_COMMAND))
    }
}
