package uz.droidxscript.reflection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

class ObjectManagerTest {

    private class TrackedCloseable : Closeable {
        val closed = AtomicBoolean(false)
        override fun close() {
            closed.set(true)
        }
    }

    @Test
    fun handleIsolationAndReleaseLifecycle_enforcedAcrossSessions() {
        val manager = ObjectManager(maxHandlesPerSession = 10)
        val descA = manager.register("sessionA", "object-a")
        val descB = manager.register("sessionB", "object-b")

        assertTrue(descA.handleId.startsWith("h-"))
        assertEquals("object-a", manager.requireHandle("sessionA", descA.handleId))
        assertEquals("object-b", manager.requireHandle("sessionB", descB.handleId))

        // Session B cannot access Session A's handle
        val crossAccess = runCatching {
            manager.requireHandle("sessionB", descA.handleId)
        }.exceptionOrNull()
        assertTrue(crossAccess is ReflectionException)
        assertEquals(ReflectionErrorCode.HANDLE_NOT_FOUND, (crossAccess as ReflectionException).code)

        // Explicit releaseHandle works once, returns false second time
        assertTrue(manager.releaseHandle("sessionA", descA.handleId))
        assertFalse(manager.releaseHandle("sessionA", descA.handleId))
        val afterRelease = runCatching {
            manager.requireHandle("sessionA", descA.handleId)
        }.exceptionOrNull()
        assertEquals(ReflectionErrorCode.HANDLE_NOT_FOUND, (afterRelease as ReflectionException).code)

        // Session B remains intact
        assertEquals("object-b", manager.requireHandle("sessionB", descB.handleId))

        // releaseSession invalidates all handles in Session B and prevents stale late registrations
        manager.releaseSession("sessionB")
        val afterSessionRelease = runCatching {
            manager.requireHandle("sessionB", descB.handleId)
        }.exceptionOrNull()
        assertEquals(ReflectionErrorCode.HANDLE_NOT_FOUND, (afterSessionRelease as ReflectionException).code)

        val staleRegister = runCatching {
            manager.register("sessionB", "late")
        }.exceptionOrNull()
        assertTrue(staleRegister is ReflectionException)
        assertEquals(ReflectionErrorCode.CANCELLED, (staleRegister as ReflectionException).code)
    }

    @Test
    fun ownedCloseablesAreClosed_whileUnownedSingletonsStayOpen() {
        val manager = ObjectManager()
        val unownedSingleton = TrackedCloseable()
        val ownedResource = TrackedCloseable()

        manager.register("s1", unownedSingleton, ownedCloseable = false)
        manager.register("s1", ownedResource, ownedCloseable = true)

        manager.releaseSession("s1")

        assertFalse("System singletons/unowned handles must not be closed", unownedSingleton.closed.get())
        assertTrue("Owned Closeable resources should be closed on session release", ownedResource.closed.get())
    }

    @Test
    fun handleLimitEnforcement_rejectsExcessHandlesWithResourceLimitExceeded() {
        val manager = ObjectManager(maxHandlesPerSession = 3)
        manager.register("s1", "a")
        manager.register("s1", "b")
        manager.register("s1", "c")

        val limitErr = runCatching {
            manager.register("s1", "d")
        }.exceptionOrNull()
        assertTrue(limitErr is ReflectionException)
        assertEquals(ReflectionErrorCode.RESOURCE_LIMIT_EXCEEDED, (limitErr as ReflectionException).code)

        // Releasing one handle frees space within limit
        assertEquals(3, manager.releaseAllHandles("s1"))
        val afterClear = manager.register("s1", "fresh")
        assertTrue(afterClear.handleId.startsWith("h-"))
    }
}
