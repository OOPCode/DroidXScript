package uz.droidxscript.bridge

import org.json.JSONArray
import org.json.JSONObject
import uz.droidxscript.background.DroidXEventBus

/**
 * Bridge module exposing opt-in inter-project Event Bus & system triggers under `droidx.events.*`.
 */
class EventsBridgeModule(
    private val eventBus: DroidXEventBus,
) : BridgeModule {

    override val namespace: String = "events"

    override fun handlers(): Map<String, BridgeMethodHandler> = mapOf(
        "events.emit" to ::handleEmit,
        "events.subscribe" to ::handleSubscribe,
        "events.unsubscribe" to ::handleUnsubscribe,
        "events.recent" to ::handleRecent,
    )

    private suspend fun handleEmit(context: BridgeContext, args: JSONObject): JSONObject {
        val topic = (args.opt("topic") as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'topic' must be a non-empty string")
        val payload = args.opt("payload")
        val event = try {
            eventBus.emit(
                sourceProjectId = context.scriptId,
                topic = topic,
                payload = payload,
            )
        } catch (iae: IllegalArgumentException) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, iae.message ?: "Invalid event", iae)
        }
        return JSONObject()
            .put("id", event.id)
            .put("topic", event.topic)
            .put("timestampMs", event.timestampMs)
    }

    private suspend fun handleSubscribe(context: BridgeContext, args: JSONObject): JSONObject {
        val topic = (args.opt("topic") as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'topic' must be a non-empty string")
        val subId = try {
            eventBus.subscribe(
                sessionId = context.sessionId,
                topic = topic,
            ) { event ->
                if (!context.isCancelled()) {
                    context.postEvent("bus_event", event.toJson())
                }
            }
        } catch (iae: IllegalArgumentException) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, iae.message ?: "Invalid subscription", iae)
        }
        return JSONObject()
            .put("subId", subId)
            .put("topic", topic)
    }

    private suspend fun handleUnsubscribe(context: BridgeContext, args: JSONObject): JSONObject {
        val subId = (args.opt("subId") as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'subId' must be a non-empty string")
        val removed = eventBus.unsubscribe(context.sessionId, subId)
        return JSONObject().put("unsubscribed", removed)
    }

    private suspend fun handleRecent(
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val topic = (args.opt("topic") as? String)?.trim()?.takeIf { it.isNotEmpty() }
        val limit = if (args.has("limit") && args.get("limit") != JSONObject.NULL) {
            (args.get("limit") as? Number)?.toInt() ?: eventBus.maxRecentEvents
        } else {
            eventBus.maxRecentEvents
        }
        val arr = JSONArray()
        for (ev in eventBus.recent(topicFilter = topic, limit = limit)) {
            arr.put(ev.toJson())
        }
        return JSONObject().put("events", arr)
    }
}
