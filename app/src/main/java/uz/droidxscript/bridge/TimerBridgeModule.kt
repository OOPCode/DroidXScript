package uz.droidxscript.bridge

import android.os.SystemClock
import org.json.JSONObject
import uz.droidxscript.runtime.TimerLimitExceededException
import uz.droidxscript.runtime.TimerManager

/**
 * Bridge module exposing `droidx.time.*` and global `setTimeout`/`setInterval` timers.
 */
class TimerBridgeModule(
    private val timerManager: TimerManager,
    private val monotonicClockMs: () -> Long = { SystemClock.elapsedRealtime() },
) : BridgeModule {

    override val namespace: String = "time"

    override fun handlers(): Map<String, BridgeMethodHandler> = mapOf(
        "time.sleep" to ::handleSleep,
        "time.setTimeout" to ::handleSetTimeout,
        "time.setInterval" to ::handleSetInterval,
        "time.clearTimer" to ::handleClearTimer,
        "time.now" to ::handleNow,
    )

    private suspend fun handleSleep(context: BridgeContext, args: JSONObject): JSONObject {
        val ms = requireLong(args, "ms")
        try {
            timerManager.sleep(ms, context.isCancelled)
        } catch (e: IllegalArgumentException) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, e.message ?: "Invalid sleep duration", e)
        }
        if (context.isCancelled()) {
            throw BridgeException(BridgeErrorCode.CANCELLED, "Sleep cancelled because bridge session closed")
        }
        return JSONObject().put("ok", true)
    }

    private suspend fun handleSetTimeout(context: BridgeContext, args: JSONObject): JSONObject {
        val timerId = requireNonBlankString(args, "timerId")
        val delayMs = requireLong(args, "delayMs")
        try {
            timerManager.scheduleTimeout(
                sessionId = context.sessionId,
                timerId = timerId,
                delayMs = delayMs,
                isCancelled = context.isCancelled,
            ) {
                if (!context.isCancelled()) {
                    context.postEvent(
                        "timer",
                        JSONObject().put("timerId", timerId).put("repeat", false),
                    )
                }
            }
        } catch (e: TimerLimitExceededException) {
            throw BridgeException(BridgeErrorCode.RESOURCE_LIMIT_EXCEEDED, e.message ?: "Timer limit exceeded", e)
        } catch (e: IllegalArgumentException) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, e.message ?: "Invalid timeout delay", e)
        }
        return JSONObject().put("timerId", timerId)
    }

    private suspend fun handleSetInterval(context: BridgeContext, args: JSONObject): JSONObject {
        val timerId = requireNonBlankString(args, "timerId")
        val intervalMs = requireLong(args, "intervalMs")
        try {
            timerManager.scheduleInterval(
                sessionId = context.sessionId,
                timerId = timerId,
                intervalMs = intervalMs,
                isCancelled = context.isCancelled,
            ) {
                if (!context.isCancelled()) {
                    context.postEvent(
                        "timer",
                        JSONObject().put("timerId", timerId).put("repeat", true),
                    )
                }
            }
        } catch (e: TimerLimitExceededException) {
            throw BridgeException(BridgeErrorCode.RESOURCE_LIMIT_EXCEEDED, e.message ?: "Timer limit exceeded", e)
        } catch (e: IllegalArgumentException) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, e.message ?: "Invalid interval", e)
        }
        return JSONObject().put("timerId", timerId)
    }

    private suspend fun handleClearTimer(context: BridgeContext, args: JSONObject): JSONObject {
        val timerId = requireNonBlankString(args, "timerId")
        val cleared = timerManager.clearTimer(context.sessionId, timerId)
        return JSONObject().put("cleared", cleared)
    }

    private suspend fun handleNow(
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        @Suppress("UNUSED_PARAMETER") args: JSONObject,
    ): JSONObject {
        return JSONObject()
            .put("epochMs", System.currentTimeMillis())
            .put("monotonicMs", monotonicClockMs())
    }

    private fun requireNonBlankString(args: JSONObject, key: String): String {
        val value = args.opt(key) as? String
        if (value.isNullOrBlank()) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument '$key' must be a non-blank string")
        }
        return value
    }

    private fun requireLong(args: JSONObject, key: String): Long {
        if (!args.has(key)) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument '$key' must be a number")
        }
        val num = args.get(key) as? Number
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument '$key' must be a number")
        val d = num.toDouble()
        if (!d.isFinite()) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument '$key' must be finite")
        }
        return num.toLong()
    }
}
