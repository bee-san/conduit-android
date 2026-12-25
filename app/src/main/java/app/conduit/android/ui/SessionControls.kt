package app.conduit.android.ui

import app.conduit.android.data.tr
import app.conduit.android.net.DashboardHttpException
import app.conduit.android.net.dashboardErrorMessage
import app.conduit.android.proto.SessionControlAction
import app.conduit.android.proto.SessionControlSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One chat's goal, loop and heartbeat for the dock above its composer (iOS `SessionControlStore` and
 * `AppState+SessionControl`). [chat] is the id to ask Hermes about; [submit] sends the turn Hermes hands
 * back when a goal resumes.
 */
class SessionControls(
    private val connection: ConduitConnection,
    private val scope: CoroutineScope,
    private val chat: () -> String?,
    private val submit: suspend (String) -> Unit,
) {
    /** Hermes' words on the last action, or why it [failed]. */
    data class Notice(val text: String, val failed: Boolean)

    data class State(
        val snapshot: SessionControlSnapshot = SessionControlSnapshot(),
        /** An action is on its way: the dock's menus wait. */
        val working: Boolean = false,
        val notice: Notice? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Counts what Hermes said, so a read that newer word overtook is dropped. */
    private var word = 0

    fun apply(snapshot: SessionControlSnapshot) {
        word++
        // A failure waits for the next action, and with no row left there is none to take.
        _state.update { it.copy(snapshot = snapshot, notice = it.notice?.takeUnless { n -> n.failed && snapshot.isEmpty }) }
    }

    /** Reads the controls. A Hermes without `session.control.read` leaves the dock as it is. */
    suspend fun refresh() {
        val id = chat() ?: return
        val before = word
        val read = try {
            connection.sessionControl(id)
        } catch (t: Exception) {
            if (t.isCancellation) throw t
            null
        }
        if (read != null && word == before) apply(read)
    }

    fun run(action: SessionControlAction) = start(action, null)

    /** Removes the criterion shown at [index]. Hermes counts them by place, so not once the list has changed. */
    fun removeCriterion(index: Int, criterion: String) {
        if (_state.value.snapshot.goal?.subgoals?.getOrNull(index) == criterion) {
            start(SessionControlAction.SubgoalRemove, index + 1)
        } else {
            show(tr("The goal's criteria changed. Pick the one to remove again."), failed = true)
        }
    }

    fun dismissNotice() = _state.update { it.copy(notice = null) }

    private fun show(text: String, failed: Boolean) = _state.update { it.copy(notice = Notice(text, failed)) }

    private fun start(action: SessionControlAction, index: Int?) {
        val id = chat() ?: return
        if (_state.value.working) return
        _state.update { it.copy(working = true, notice = null) }
        // Leaving the chat must not stop this halfway: a goal Hermes resumed stands still until its turn is sent.
        scope.launch {
            withContext(NonCancellable) {
                try {
                    val answer = connection.runSessionControl(id, action, index)
                    if (answer.snapshot != null) apply(answer.snapshot) else refresh()
                    answer.note?.let { show(it, failed = false) }
                    answer.prompt?.let { submit(it) }
                } catch (t: Exception) {
                    if (t.isCancellation) throw t
                    show(if (isSocketDown(t)) tr(DashboardHttpException.NETWORK_MESSAGE) else dashboardErrorMessage(t), failed = true)
                } finally {
                    _state.update { it.copy(working = false) }
                }
            }
        }
    }

    /** A request Hermes didn't answer in time is a [CancellationException] too, but only that request ended. */
    private val Exception.isCancellation get() = this is CancellationException && this !is TimeoutCancellationException
}
