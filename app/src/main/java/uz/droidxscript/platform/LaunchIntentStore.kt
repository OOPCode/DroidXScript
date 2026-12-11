package uz.droidxscript.platform

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

data class InboundIntentPayload(
    val action: String,
    val mimeType: String? = null,
    val text: String? = null,
    val subject: String? = null,
    val projectId: String? = null,
    val receivedAtMs: Long = System.currentTimeMillis(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("action", action)
        .put("mimeType", mimeType ?: JSONObject.NULL)
        .put("text", text ?: JSONObject.NULL)
        .put("subject", subject ?: JSONObject.NULL)
        .put("projectId", projectId ?: JSONObject.NULL)
        .put("receivedAtMs", receivedAtMs)
}

/**
 * Holds the latest inbound Android Share / Process-Text / Shortcut intent payload so scripts
 * can inspect it via `droidx.intents.getLastIntent()`.
 */
class LaunchIntentStore {

    private val lock = Any()
    private val _latest = MutableStateFlow<InboundIntentPayload?>(null)
    val latest: StateFlow<InboundIntentPayload?> = _latest.asStateFlow()

    fun record(payload: InboundIntentPayload) {
        synchronized(lock) {
            _latest.value = payload
        }
    }

    fun peek(): InboundIntentPayload? = synchronized(lock) { _latest.value }

    fun consume(): InboundIntentPayload? = synchronized(lock) {
        val cur = _latest.value
        _latest.value = null
        cur
    }
}
