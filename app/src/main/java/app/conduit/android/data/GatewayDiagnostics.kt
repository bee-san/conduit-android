package app.conduit.android.data

import app.conduit.android.push.DashboardRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** What the gateway says about itself (iOS `GatewayDiagnostics`). A null part couldn't be read. */
data class GatewayDiagnostics(val status: Status?, val connectors: List<Connector>?, val logs: List<String>?) {
    data class Status(val running: Boolean?, val state: String?, val version: String?, val pid: Int?)
    data class Connector(val name: String, val state: String, val error: String?)

    companion object {
        /** The three reads iOS makes (`refreshGatewayDiagnostics`), each failing on its own. */
        suspend fun load(request: DashboardRequest, profile: String): GatewayDiagnostics = coroutineScope {
            suspend fun read(path: String, vararg query: Pair<String, String>): JsonObject? = try {
                request.request("GET", path, profile, query.toList(), null)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val status = async { read("/api/status") }
            val platforms = async { read("/api/messaging/platforms") }
            val logs = async { read("/api/logs", "lines" to "80", "component" to "gateway") }
            GatewayDiagnostics(status.await()?.let(::status), platforms.await()?.let(::connectors), logs.await()?.let(::logs))
        }

        private fun JsonObject.value(name: String) = this[name] as? JsonPrimitive
        private fun JsonObject.text(name: String) = value(name)?.contentOrNull?.takeIf { it.isNotBlank() }

        private fun status(o: JsonObject) =
            Status(o.value("gateway_running")?.booleanOrNull, o.text("gateway_state"), o.text("version"), o.value("gateway_pid")?.intOrNull)

        private fun connectors(o: JsonObject) = (o["platforms"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            .filter { it.value("configured")?.booleanOrNull != false }
            .map {
                Connector(
                    name = it.text("name") ?: it.text("platform") ?: tr("Connector"),
                    state = it.text("state") ?: it.text("status") ?: "unknown",
                    error = (it.text("error_message") ?: it.text("error"))?.let(DiagLog::redact),
                )
            }

        private fun logs(o: JsonObject) = (o["lines"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trimEnd()?.let(DiagLog::redact) }
    }
}
