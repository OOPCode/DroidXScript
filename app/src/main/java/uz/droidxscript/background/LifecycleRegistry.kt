package uz.droidxscript.background

import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

data class LifecycleStateInfo(
    val projectId: String,
    val isBackground: Boolean,
    val trigger: String,
    val keepAlive: Boolean,
)

data class KeepAliveChangeResult(
    val keepAlive: Boolean,
    val isBackground: Boolean,
    val applied: Boolean,
)

/**
 * Contract exposed to `LifecycleBridgeModule` for reading background state, toggling keep-alive,
 * and handling graceful `onStop` acknowledgment.
 */
interface LifecycleController {
    fun getState(sessionId: String, fallbackProjectId: String): LifecycleStateInfo
    fun setKeepAlive(sessionId: String, fallbackProjectId: String, enabled: Boolean): KeepAliveChangeResult
    fun markOnStopRegistered(sessionId: String)
    fun ackStop(sessionId: String)
}

/**
 * Thread-safe per-session lifecycle registry shared between interactive/REPL isolates,
 * background service isolates, and headless JobScheduler isolates.
 */
class LifecycleRegistry : LifecycleController {

    private class SessionEntry(
        val projectId: String,
        val isBackground: Boolean,
        val trigger: String,
        val keepAlive: AtomicBoolean,
        val onStopRegistered: AtomicBoolean = AtomicBoolean(false),
        val onKeepAliveChanged: ((Boolean) -> Unit)? = null,
        @Volatile var stopAckDeferred: CompletableDeferred<Unit>? = null,
    )

    private val entries = ConcurrentHashMap<String, SessionEntry>()

    fun registerSession(
        sessionId: String,
        projectId: String,
        isBackground: Boolean,
        trigger: ExecutionTrigger,
        initialKeepAlive: Boolean = false,
        onKeepAliveChanged: ((Boolean) -> Unit)? = null,
    ) {
        entries[sessionId] = SessionEntry(
            projectId = projectId,
            isBackground = isBackground,
            trigger = trigger.name.lowercase(),
            keepAlive = AtomicBoolean(initialKeepAlive),
            onKeepAliveChanged = onKeepAliveChanged,
        )
    }

    fun unregisterSession(sessionId: String) {
        val removed = entries.remove(sessionId)
        removed?.stopAckDeferred?.complete(Unit)
    }

    override fun getState(sessionId: String, fallbackProjectId: String): LifecycleStateInfo {
        val entry = entries[sessionId]
            ?: return LifecycleStateInfo(
                projectId = fallbackProjectId,
                isBackground = false,
                trigger = "interactive",
                keepAlive = false,
            )
        return LifecycleStateInfo(
            projectId = entry.projectId,
            isBackground = entry.isBackground,
            trigger = entry.trigger,
            keepAlive = entry.keepAlive.get(),
        )
    }

    override fun setKeepAlive(
        sessionId: String,
        fallbackProjectId: String,
        enabled: Boolean,
    ): KeepAliveChangeResult {
        val entry = entries[sessionId]
            ?: return KeepAliveChangeResult(
                keepAlive = false,
                isBackground = false,
                applied = false,
            )
        if (!entry.isBackground) {
            return KeepAliveChangeResult(
                keepAlive = false,
                isBackground = false,
                applied = false,
            )
        }
        entry.keepAlive.set(enabled)
        entry.onKeepAliveChanged?.invoke(enabled)
        return KeepAliveChangeResult(
            keepAlive = enabled,
            isBackground = true,
            applied = true,
        )
    }

    fun isKeepAlive(sessionId: String): Boolean = entries[sessionId]?.keepAlive?.get() == true

    override fun markOnStopRegistered(sessionId: String) {
        entries[sessionId]?.onStopRegistered?.set(true)
    }

    fun hasOnStopHandler(sessionId: String): Boolean = entries[sessionId]?.onStopRegistered?.get() == true

    fun prepareStopAck(sessionId: String): CompletableDeferred<Unit> {
        val deferred = CompletableDeferred<Unit>()
        val entry = entries[sessionId]
        if (entry == null) {
            deferred.complete(Unit)
        } else {
            entry.stopAckDeferred = deferred
        }
        return deferred
    }

    override fun ackStop(sessionId: String) {
        entries[sessionId]?.stopAckDeferred?.complete(Unit)
    }
}
