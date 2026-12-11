package uz.droidxscript.bridge

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uz.droidxscript.runtime.TimerManager
import java.util.concurrent.CopyOnWriteArrayList

class TimerBridgeModuleTest {

    @Test
    fun timers_supportSleepSetTimeoutClearTimerSetIntervalAndCap() = runTest {
        val timerManager = TimerManager(maxTimersPerSession = 2, minIntervalMs = 15L)
        try {
            val module = TimerBridgeModule(timerManager, monotonicClockMs = { 12345L })
            val dispatcher = BridgeDispatcher(listOf(module))
            val events = CopyOnWriteArrayList<Pair<String, Boolean>>()
            val ctx = BridgeContext(
                scriptId = "test",
                sessionId = "sess-timer",
                postEvent = { event, payload ->
                    if (event == "timer") {
                        events.add(payload.getString("timerId") to payload.getBoolean("repeat"))
                    }
                },
            )

            // time.now
            val nowResp = JSONObject(
                dispatcher.dispatch(InboundBridgeMessage.Request("1", "time.now", JSONObject()), ctx)
            )
            assertTrue(nowResp.getBoolean("success"))
            assertEquals(12345L, nowResp.getJSONObject("result").getLong("monotonicMs"))

            // time.sleep
            val sleepResp = JSONObject(
                dispatcher.dispatch(InboundBridgeMessage.Request("2", "time.sleep", JSONObject().put("ms", 10)), ctx)
            )
            assertTrue(sleepResp.getBoolean("success"))

            // Negative sleep rejected
            val badSleep = JSONObject(
                dispatcher.dispatch(InboundBridgeMessage.Request("3", "time.sleep", JSONObject().put("ms", -5)), ctx)
            )
            assertFalse(badSleep.getBoolean("success"))
            assertEquals(BridgeErrorCode.INVALID_ARGS.name, badSleep.getJSONObject("error").getString("code"))

            // setTimeout fires once
            val t1 = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "4",
                        "time.setTimeout",
                        JSONObject().put("timerId", "t-1").put("delayMs", 20),
                    ),
                    ctx,
                )
            )
            assertTrue(t1.getBoolean("success"))

            // setTimeout + clearTimer prevents firing
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "5",
                    "time.setTimeout",
                    JSONObject().put("timerId", "t-2").put("delayMs", 150),
                ),
                ctx,
            )
            // 3rd concurrent timer exceeds cap of 2
            val capErr = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "6",
                        "time.setTimeout",
                        JSONObject().put("timerId", "t-3").put("delayMs", 150),
                    ),
                    ctx,
                )
            )
            assertFalse(capErr.getBoolean("success"))
            assertEquals(BridgeErrorCode.RESOURCE_LIMIT_EXCEEDED.name, capErr.getJSONObject("error").getString("code"))

            val clearResp = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request("7", "time.clearTimer", JSONObject().put("timerId", "t-2")),
                    ctx,
                )
            )
            assertTrue(clearResp.getJSONObject("result").getBoolean("cleared"))

            // Wait briefly on real wall-clock for t-1 (TimerManager uses Dispatchers.Default)
            var waited = 0
            while (events.isEmpty() && waited < 1000) {
                Thread.sleep(15)
                waited += 15
            }
            assertEquals(listOf("t-1" to false), events.toList())

            // setInterval fires and stops after releaseSession
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "8",
                    "time.setInterval",
                    JSONObject().put("timerId", "t-int").put("intervalMs", 15),
                ),
                ctx,
            )
            var intWaited = 0
            while (events.count { it.first == "t-int" } < 2 && intWaited < 1000) {
                Thread.sleep(15)
                intWaited += 15
            }
            assertTrue(events.count { it.first == "t-int" && it.second } >= 2)

            timerManager.releaseSession("sess-timer")
            assertEquals(0, timerManager.activeTimerCount("sess-timer"))
            delay(10)
        } finally {
            timerManager.shutdown()
        }
    }

    @Test
    fun zeroDelayTimeouts_doNotLeakDeadTimerEntries() {
        val timerManager = TimerManager(maxTimersPerSession = 2)
        try {
            val fired = CopyOnWriteArrayList<String>()
            for (i in 1..25) {
                val id = "z-$i"
                timerManager.scheduleTimeout(
                    sessionId = "sess-zero",
                    timerId = id,
                    delayMs = 0L,
                    isCancelled = { false },
                    onFire = { fired.add(id) },
                )
                var waited = 0
                while (fired.size < i && waited < 1000) {
                    Thread.sleep(5)
                    waited += 5
                }
            }
            assertEquals(25, fired.size)
            var settle = 0
            while (timerManager.activeTimerCount("sess-zero") > 0 && settle < 500) {
                Thread.sleep(5)
                settle += 5
            }
            assertEquals(0, timerManager.activeTimerCount("sess-zero"))
        } finally {
            timerManager.shutdown()
        }
    }

    @Test
    fun timers_allowDelaysOverFiveMinutesWhileSleepRemainsCapped() = runTest {
        val timerManager = TimerManager()
        try {
            val module = TimerBridgeModule(timerManager)
            val dispatcher = BridgeDispatcher(listOf(module))
            val ctx = BridgeContext("p1", "sess-long-timer")

            val longTimeout = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "1",
                        "time.setTimeout",
                        JSONObject().put("timerId", "t-long").put("delayMs", 600_000L),
                    ),
                    ctx,
                )
            )
            assertTrue("Expected 10-minute setTimeout to succeed: $longTimeout", longTimeout.getBoolean("success"))

            val longSleep = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request("2", "time.sleep", JSONObject().put("ms", 600_000L)),
                    ctx,
                )
            )
            assertFalse(longSleep.getBoolean("success"))
            assertEquals(BridgeErrorCode.INVALID_ARGS.name, longSleep.getJSONObject("error").getString("code"))

            timerManager.releaseSession("sess-long-timer")
        } finally {
            timerManager.shutdown()
        }
    }
}
