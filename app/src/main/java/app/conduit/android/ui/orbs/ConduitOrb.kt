package app.conduit.android.ui.orbs

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import app.conduit.android.data.BotLiveStep
import app.conduit.android.data.BotPortraitStatus
import app.conduit.android.data.HermesToolCategory
import app.conduit.android.ui.LiquidOrbFramePolicy
import app.conduit.android.ui.readThermalStatus
import app.conduit.android.ui.registerThermalListener
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.isReduceMotionEnabled
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Locale

/** Ref-counted Power Save + API 29+ thermal observer shared by all active orbs. */
private object DeviceMotionObserver {
    val allowsMotion = MutableStateFlow(true)
    private var refs = 0
    private var powerSave = false
    private var thermal = LiquidOrbFramePolicy.THERMAL_NONE
    private var cleanup: (() -> Unit)? = null

    @Synchronized
    private fun update(ps: Boolean = powerSave, th: Int = thermal) {
        powerSave = ps
        thermal = th
        allowsMotion.value = ConduitOrb.moves(ps, th)
    }

    @Synchronized
    fun retain(context: Context) {
        if (refs++ > 0) return
        val app = context.applicationContext ?: context
        val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
        update(pm?.isPowerSaveMode == true, readThermalStatus(pm))
        val br = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) = update(ps = pm?.isPowerSaveMode == true)
        }
        val registered = runCatching {
            ContextCompat.registerReceiver(app, br, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        }.isSuccess
        val unregThermal = registerThermalListener(pm) { update(th = it) }
        cleanup = { if (registered) runCatching { app.unregisterReceiver(br) }; unregThermal() }
    }

    @Synchronized
    fun release() {
        if (refs <= 0 || --refs > 0) return
        cleanup?.invoke()
        cleanup = null
    }
}

/** True when decorative motion is permitted (not Reduce Motion, Power Save, moderate+ thermal, or backgrounded). */
@Composable
fun rememberDeviceMotionAllowed(): Boolean {
    val context = LocalContext.current
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val resumed = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    // Read again on each return: animations are turned off in Settings, away from the app.
    val reduceMotion = remember(context, resumed) { isReduceMotionEnabled(context) }
    DisposableEffect(context) {
        DeviceMotionObserver.retain(context)
        onDispose { DeviceMotionObserver.release() }
    }
    val deviceAllows by DeviceMotionObserver.allowsMotion.collectAsState()
    return !reduceMotion && resumed && deviceAllows
}

/** Activity-mapped working-blue orb (iOS `ConduitOrb.swift`). Always pair with readable text. */
@Composable
fun ConduitOrb(
    state: OrbState = OrbState.Working,
    size: OrbSize = OrbSize.Px20,
    displaySize: Dp? = null,
    moving: Boolean = true,
    modifier: Modifier = Modifier,
) {
    ThinkingOrb(
        state = state,
        size = size,
        paused = !moving || !rememberDeviceMotionAllowed(),
        displaySize = displaySize,
        tint = ConduitColors.WorkingOrb,
        modifier = modifier,
    )
}

/** Pure policy and Hermes-activity mapping helpers matching iOS `ConduitOrb`. */
object ConduitOrb {
    private val toolRules = listOf(
        OrbState.Searching to listOf("search", "read", "extract", "browser", "fetch", "recall", "lookup", "find", "grep", "list", "vision"),
        OrbState.Solving to listOf("terminal", "exec", "code", "patch", "write", "edit", "shell", "process", "run"),
        OrbState.Connecting to listOf("delegate", "message", "send", "mcp_", "handoff"),
    )

    fun isThermalThrottled(thermalStatus: Int): Boolean = thermalStatus >= LiquidOrbFramePolicy.THERMAL_MODERATE
    fun moves(powerSave: Boolean, thermalThrottled: Boolean): Boolean = !powerSave && !thermalThrottled
    fun moves(powerSave: Boolean, thermalStatus: Int): Boolean = moves(powerSave, isThermalThrottled(thermalStatus))

    fun stateForTool(name: String?): OrbState {
        val tool = name?.lowercase(Locale.ROOT).orEmpty()
        if (tool.isEmpty()) return OrbState.Working
        return toolRules.firstOrNull { (_, words) -> words.any { it in tool } }?.first ?: OrbState.Working
    }

    fun waitsOnPerson(step: BotLiveStep?): Boolean =
        step?.phase == BotLiveStep.Phase.APPROVAL || step?.phase == BotLiveStep.Phase.INPUT

    fun stateForStep(step: BotLiveStep?): OrbState = when (step?.phase) {
        BotLiveStep.Phase.THINKING -> OrbState.Composing
        BotLiveStep.Phase.TOOL -> when (step.tool) {
            HermesToolCategory.TERMINAL, HermesToolCategory.CODE -> OrbState.Solving
            HermesToolCategory.FILES, HermesToolCategory.WEB, HermesToolCategory.BROWSER -> OrbState.Searching
            HermesToolCategory.AGENTS, HermesToolCategory.MESSAGES -> OrbState.Connecting
            else -> OrbState.Working
        }
        else -> OrbState.Working
    }

    fun stateForPortrait(status: BotPortraitStatus): OrbState? = when (status) {
        is BotPortraitStatus.Working -> OrbState.Working
        is BotPortraitStatus.Replying -> when {
            waitsOnPerson(status.liveStep) -> null
            status.liveStep != null -> stateForStep(status.liveStep)
            else -> OrbState.Composing
        }
        else -> null
    }
}
