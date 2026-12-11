package uz.droidxscript.background

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DroidXEventBusTest {

    @Test
    fun eventBus_supportsExactAndWildcardSubscriptionsHistoryAndCleanup() {
        val bus = DroidXEventBus(maxRecentEvents = 3)
        val receivedA = mutableListOf<String>()
        val receivedWild = mutableListOf<String>()

        val subA = bus.subscribe("s1", "sensor.alert") { receivedA += it.topic }
        bus.subscribe("s2", "*") { receivedWild += it.topic }

        bus.emit("p1", "sensor.alert", JSONObject().put("v", 99))
        bus.emit("p1", "other.topic", "ping")
        bus.emit("p2", "t3", 3)
        bus.emit("p2", "t4", 4)

        assertEquals(listOf("sensor.alert"), receivedA)
        assertEquals(listOf("sensor.alert", "other.topic", "t3", "t4"), receivedWild)

        // Ring buffer caps at maxRecentEvents = 3
        val recent = bus.recent()
        assertEquals(listOf("other.topic", "t3", "t4"), recent.map { it.topic })

        assertTrue(bus.unsubscribe("s1", subA))
        assertFalse(bus.unsubscribe("s1", subA))
        assertEquals(1, bus.releaseSession("s2"))

        bus.emit("p1", "sensor.alert", "ignored")
        assertEquals(listOf("sensor.alert"), receivedA)
    }
}
