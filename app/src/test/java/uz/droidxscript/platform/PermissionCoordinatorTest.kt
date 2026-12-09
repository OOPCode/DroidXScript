package uz.droidxscript.platform

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PermissionCoordinatorTest {

    @Test
    fun requestMultiple_completesWhenOnPermissionsResultArrives() = runTest {
        val granted = mutableSetOf("android.permission.INTERNET")
        val launched = CompletableDeferred<List<String>>()
        val coordinator = PermissionCoordinator(
            appContext = null,
            permissionChecker = { _, perm -> perm in granted },
            mainDispatcherProvider = { Dispatchers.Unconfined },
        )
        val hostToken = Any()
        coordinator.attachHost(
            token = hostToken,
            isAlive = { true },
            launch = { perms -> launched.complete(perms.toList()) },
        )

        val requestJob = async {
            coordinator.requestMultiple(
                listOf("android.permission.INTERNET", "android.permission.CAMERA")
            )
        }

        val requested = launched.await()
        assertEquals(listOf("android.permission.CAMERA"), requested)

        granted.add("android.permission.CAMERA")
        coordinator.onPermissionsResult(mapOf("android.permission.CAMERA" to true))

        val result = requestJob.await()
        assertEquals(true, result["android.permission.INTERNET"])
        assertEquals(true, result["android.permission.CAMERA"])
    }

    @Test
    fun detach_withoutConfigChange_cancelsPendingRequest() = runTest {
        val launched = CompletableDeferred<List<String>>()
        val coordinator = PermissionCoordinator(
            appContext = null,
            permissionChecker = { _, _ -> false },
            mainDispatcherProvider = { Dispatchers.Unconfined },
        )
        val hostToken = Any()
        coordinator.attachHost(
            token = hostToken,
            isAlive = { true },
            launch = { perms -> launched.complete(perms.toList()) },
        )

        val requestJob = async {
            try {
                coordinator.requestPermission("android.permission.CAMERA")
                fail("Expected PermissionCoordinatorException")
            } catch (e: PermissionCoordinatorException) {
                e.kind
            }
        }

        launched.await()
        coordinator.detachHost(hostToken, isChangingConfigurations = false)

        assertEquals(PermissionFailureKind.CANCELLED, requestJob.await())
    }

    @Test
    fun detach_duringConfigChange_preservesPendingRequestUntilRecreatedHostDeliversResult() = runTest {
        val launched = CompletableDeferred<List<String>>()
        val coordinator = PermissionCoordinator(
            appContext = null,
            permissionChecker = { _, _ -> false },
            mainDispatcherProvider = { Dispatchers.Unconfined },
        )
        val oldHost = Any()
        val newHost = Any()
        coordinator.attachHost(
            token = oldHost,
            isAlive = { true },
            launch = { perms -> launched.complete(perms.toList()) },
        )

        val requestJob = async {
            coordinator.requestPermission("android.permission.CAMERA")
        }

        launched.await()
        // Simulate rotation: old Activity detaches with isChangingConfigurations = true,
        // new Activity attaches and receives the system permission result.
        coordinator.detachHost(oldHost, isChangingConfigurations = true)
        coordinator.attachHost(token = newHost, isAlive = { true }, launch = {})
        coordinator.onPermissionsResult(mapOf("android.permission.CAMERA" to true))

        assertTrue(requestJob.await())
    }

    @Test
    fun requestPermission_failsWithUnsupported_whenHostNotAlive() = runTest {
        val coordinator = PermissionCoordinator(
            appContext = null,
            permissionChecker = { _, _ -> false },
            mainDispatcherProvider = { Dispatchers.Unconfined },
        )
        val hostToken = Any()
        coordinator.attachHost(
            token = hostToken,
            isAlive = { false },
            launch = {},
        )

        try {
            coordinator.requestPermission("android.permission.CAMERA")
            fail("Expected PermissionCoordinatorException")
        } catch (e: PermissionCoordinatorException) {
            assertEquals(PermissionFailureKind.UNSUPPORTED, e.kind)
        }
        assertFalse(coordinator.checkPermission("android.permission.CAMERA"))
    }
}
