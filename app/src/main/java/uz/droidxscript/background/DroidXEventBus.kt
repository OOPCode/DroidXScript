package uz.droidxscript.background

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

data class BusEvent(
    val id: Long,
    val topic: String,
    val sourceProjectId: String,
    val payload: Any?,
    val timestampMs: Long,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("topic", topic)
        .put("sourceProjectId", sourceProjectId)
        .put("payload", payload ?: JSONObject.NULL)
        .put("timestampMs", timestampMs)
}

/**
 * In-process thread-safe publish/subscribe Event Bus connecting isolates (`droidx.events.*`)
 * and OS-level system triggers (`system.*`) with wildcard matching and bounded history.
 */
class DroidXEventBus(
    val maxSubscriptionsPerSession: Int = MAX_SUBSCRIPTIONS_PER_SESSION,
    val maxRecentEvents: Int = MAX_RECENT_EVENTS,
    val maxPayloadBytes: Int = MAX_PAYLOAD_BYTES,
) {
    private data class Subscription(
        val subId: String,
        val sessionId: String,
        val topic: String,
        val listener: (BusEvent) -> Unit,
    )

    private val nextEventId = AtomicLong(0L)
    private val nextSubId = AtomicLong(0L)
    private val subscriptionsBySession = ConcurrentHashMap<String, ConcurrentHashMap<String, Subscription>>()
    private val recentEvents = ArrayDeque<BusEvent>()
    private val recentLock = Any()

    fun emit(
        sourceProjectId: String,
        topic: String,
        payload: Any? = null,
    ): BusEvent {
        val cleanTopic = topic.trim()
        require(cleanTopic.isNotEmpty() && cleanTopic.length <= MAX_TOPIC_LENGTH) {
            "Event topic must be 1..$MAX_TOPIC_LENGTH characters"
        }
        require('\n' !in cleanTopic && '\r' !in cleanTopic && '\u0000' !in cleanTopic) {
            "Event topic contains invalid characters"
        }
        val normalizedPayload = normalizePayload(payload)
        val event = BusEvent(
            id = nextEventId.incrementAndGet(),
            topic = cleanTopic,
            sourceProjectId = sourceProjectId,
            payload = normalizedPayload,
            timestampMs = System.currentTimeMillis(),
        )
        if (event.toJson().toString().toByteArray(Charsets.UTF_8).size > maxPayloadBytes) {
            throw IllegalArgumentException("Event payload exceeds $maxPayloadBytes byte limit")
        }

        synchronized(recentLock) {
            recentEvents.addLast(event)
            while (recentEvents.size > maxRecentEvents) {
                recentEvents.removeFirst()
            }
        }

        val matching = ArrayList<Subscription>()
        for (sessionMap in subscriptionsBySession.values) {
            synchronized(sessionMap) {
                for (sub in sessionMap.values) {
                    if (sub.topic == "*" || sub.topic == cleanTopic) {
                        matching.add(sub)
                    }
                }
            }
        }
        for (sub in matching) {
            runCatching { sub.listener(event) }
        }
        return event
    }

    fun subscribe(
        sessionId: String,
        topic: String,
        listener: (BusEvent) -> Unit,
    ): String {
        require(sessionId.isNotBlank()) { "sessionId must not be blank" }
        val cleanTopic = topic.trim()
        require(cleanTopic.isNotEmpty() && cleanTopic.length <= MAX_TOPIC_LENGTH) {
            "Event topic must be 1..$MAX_TOPIC_LENGTH characters"
        }
        val subId = "sub-${nextSubId.incrementAndGet()}"
        val sessionMap = subscriptionsBySession.computeIfAbsent(sessionId) { ConcurrentHashMap() }
        synchronized(sessionMap) {
            require(sessionMap.size < maxSubscriptionsPerSession) {
                "Event subscription limit ($maxSubscriptionsPerSession) exceeded for session"
            }
            sessionMap[subId] = Subscription(
                subId = subId,
                sessionId = sessionId,
                topic = cleanTopic,
                listener = listener,
            )
        }
        return subId
    }

    fun unsubscribe(sessionId: String, subId: String): Boolean {
        val sessionMap = subscriptionsBySession[sessionId] ?: return false
        return synchronized(sessionMap) {
            sessionMap.remove(subId) != null
        }
    }

    fun recent(topicFilter: String? = null, limit: Int = maxRecentEvents): List<BusEvent> {
        val boundedLimit = limit.coerceIn(1, maxRecentEvents)
        val filter = topicFilter?.trim()?.takeIf { it.isNotEmpty() }
        synchronized(recentLock) {
            return recentEvents
                .filter { filter == null || filter == "*" || it.topic == filter }
                .takeLast(boundedLimit)
        }
    }

    fun releaseSession(sessionId: String): Int {
        val removed = subscriptionsBySession.remove(sessionId) ?: return 0
        return synchronized(removed) {
            val size = removed.size
            removed.clear()
            size
        }
    }

    private fun normalizePayload(payload: Any?): Any? {
        return when (payload) {
            null, JSONObject.NULL -> null
            is Boolean, is Number, is String, is JSONObject, is JSONArray -> payload
            else -> payload.toString()
        }
    }

    companion object {
        const val MAX_SUBSCRIPTIONS_PER_SESSION = 64
        const val MAX_RECENT_EVENTS = 32
        const val MAX_PAYLOAD_BYTES = 64 * 1024
        const val MAX_TOPIC_LENGTH = 128
    }
}
