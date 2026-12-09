package uz.droidxscript.reflection

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong

/**
 * Thread-safe, session-scoped native object handle manager with deterministic cleanup and
 * per-session capacity limits.
 */
class ObjectManager(
    val maxHandlesPerSession: Int = DEFAULT_MAX_HANDLES_PER_SESSION,
) {
    private data class HandleEntry(
        val id: String,
        val instance: Any,
        val className: String,
        val ownedCloseable: Boolean,
    )

    private class SessionStore {
        val handles = LinkedHashMap<String, HandleEntry>()
        var released: Boolean = false
    }

    private val nextHandleSeq = AtomicLong(0L)
    private val sessions = ConcurrentHashMap<String, SessionStore>()
    private val releasedSessionIds = ConcurrentHashMap.newKeySet<String>()
    private val releasedOrder = ConcurrentLinkedQueue<String>()

    /**
     * Marks a [sessionId] as active (clearing any historical tombstone if the ID is reused).
     */
    fun beginSession(sessionId: String) {
        validateSessionId(sessionId)
        releasedSessionIds.remove(sessionId)
        val existing = sessions[sessionId]
        if (existing != null) {
            synchronized(existing) {
                existing.released = false
            }
        }
    }

    /**
     * Registers [instance] under [sessionId] and returns a JSON-ready [NativeHandleDescriptor].
     */
    fun register(
        sessionId: String,
        instance: Any,
        ownedCloseable: Boolean = false,
    ): NativeHandleDescriptor {
        validateSessionId(sessionId)
        if (releasedSessionIds.contains(sessionId)) {
            throw ReflectionException(
                ReflectionErrorCode.CANCELLED,
                "Session '$sessionId' has already been released",
            )
        }

        val store = sessions.computeIfAbsent(sessionId) { SessionStore() }
        val handleId = "h-${nextHandleSeq.incrementAndGet()}"
        val className = instance.javaClass.name

        synchronized(store) {
            if (store.released || releasedSessionIds.contains(sessionId)) {
                throw ReflectionException(
                    ReflectionErrorCode.CANCELLED,
                    "Session '$sessionId' has already been released",
                )
            }
            if (store.handles.size >= maxHandlesPerSession) {
                throw ReflectionException(
                    ReflectionErrorCode.RESOURCE_LIMIT_EXCEEDED,
                    "Session handle limit ($maxHandlesPerSession) exceeded for '$sessionId'",
                )
            }
            store.handles[handleId] = HandleEntry(
                id = handleId,
                instance = instance,
                className = className,
                ownedCloseable = ownedCloseable,
            )
        }

        return NativeHandleDescriptor(handleId = handleId, className = className)
    }

    fun requireHandle(sessionId: String, handleId: String): Any {
        return requireEntry(sessionId, handleId).instance
    }

    fun requireDescriptor(sessionId: String, handleId: String): NativeHandleDescriptor {
        val entry = requireEntry(sessionId, handleId)
        return NativeHandleDescriptor(handleId = entry.id, className = entry.className)
    }

    /**
     * Releases a single [handleId] inside [sessionId]. Returns `false` if not present.
     */
    fun releaseHandle(sessionId: String, handleId: String): Boolean {
        val store = sessions[sessionId] ?: return false
        val removed = synchronized(store) {
            if (store.released) return false
            store.handles.remove(handleId)
        } ?: return false
        closeIfOwned(removed)
        return true
    }

    /**
     * Releases all handles currently held for [sessionId] without terminating the session itself.
     */
    fun releaseAllHandles(sessionId: String): Int {
        val store = sessions[sessionId] ?: return 0
        val drained = synchronized(store) {
            if (store.released || store.handles.isEmpty()) return 0
            val copy = store.handles.values.toList()
            store.handles.clear()
            copy
        }
        drained.forEach(::closeIfOwned)
        return drained.size
    }

    /**
     * Releases all handles for [sessionId] and permanently invalidates the session against
     * stale in-flight registrations.
     */
    fun releaseSession(sessionId: String) {
        recordReleasedTombstone(sessionId)
        val store = sessions.remove(sessionId) ?: return
        val drained = synchronized(store) {
            store.released = true
            val copy = store.handles.values.toList()
            store.handles.clear()
            copy
        }
        drained.forEach(::closeIfOwned)
    }

    fun releaseAllSessions() {
        val keys = sessions.keys.toList()
        for (key in keys) {
            releaseSession(key)
        }
    }

    fun activeHandleCount(sessionId: String): Int {
        val store = sessions[sessionId] ?: return 0
        return synchronized(store) {
            if (store.released) 0 else store.handles.size
        }
    }

    private fun requireEntry(sessionId: String, handleId: String): HandleEntry {
        if (handleId.isBlank()) {
            throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Handle ID must not be blank")
        }
        val store = sessions[sessionId]
            ?: throw ReflectionException(
                ReflectionErrorCode.HANDLE_NOT_FOUND,
                "Handle '$handleId' not found in active session",
            )
        val entry = synchronized(store) {
            if (store.released) null else store.handles[handleId]
        }
        return entry ?: throw ReflectionException(
            ReflectionErrorCode.HANDLE_NOT_FOUND,
            "Handle '$handleId' not found or already released",
        )
    }

    private fun closeIfOwned(entry: HandleEntry) {
        if (!entry.ownedCloseable) return
        val closeable = entry.instance as? AutoCloseable ?: return
        runCatching { closeable.close() }
    }

    private fun validateSessionId(sessionId: String) {
        if (sessionId.isBlank()) {
            throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Session ID must not be blank")
        }
    }

    private fun recordReleasedTombstone(sessionId: String) {
        if (releasedSessionIds.add(sessionId)) {
            releasedOrder.add(sessionId)
            while (releasedOrder.size > MAX_RELEASED_TOMBSTONES) {
                val oldest = releasedOrder.poll() ?: break
                releasedSessionIds.remove(oldest)
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_HANDLES_PER_SESSION = 512
        private const val MAX_RELEASED_TOMBSTONES = 2048
    }
}
