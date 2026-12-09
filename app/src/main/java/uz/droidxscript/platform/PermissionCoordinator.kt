package uz.droidxscript.platform

import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

enum class PermissionFailureKind {
    INVALID_ARGS,
    UNSUPPORTED,
    CANCELLED,
}

class PermissionCoordinatorException(
    val kind: PermissionFailureKind,
    override val message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/**
 * Coordinates Android permission checks and serialized runtime permission requests delegated
 * through an attached foreground [ComponentActivity].
 */
class PermissionCoordinator(
    private val appContext: Context?,
    private val permissionChecker: (Context?, String) -> Boolean = { ctx, perm ->
        ctx != null && ContextCompat.checkSelfPermission(ctx, perm) == PackageManager.PERMISSION_GRANTED
    },
    private val mainDispatcherProvider: () -> CoroutineDispatcher = { Dispatchers.Main.immediate },
) {
    private val requestMutex = Mutex()
    private val launcherLock = Any()
    private var attachedHostToken: WeakReference<Any>? = null
    private var attachedHostAlive: (() -> Boolean)? = null
    private var attachedLaunch: ((Array<String>) -> Unit)? = null
    private var pendingDeferred: CompletableDeferred<Map<String, Boolean>>? = null

    fun attach(activity: ComponentActivity, launcher: ActivityResultLauncher<Array<String>>) {
        val activityRef = WeakReference(activity)
        attachHost(
            token = activity,
            isAlive = {
                val act = activityRef.get()
                act != null && !act.isFinishing && !act.isDestroyed
            },
            launch = { perms -> launcher.launch(perms) },
        )
    }

    fun detach(activity: ComponentActivity, isChangingConfigurations: Boolean = false) {
        detachHost(token = activity, isChangingConfigurations = isChangingConfigurations)
    }

    internal fun attachHost(
        token: Any,
        isAlive: () -> Boolean,
        launch: (Array<String>) -> Unit,
    ) {
        synchronized(launcherLock) {
            attachedHostToken = WeakReference(token)
            attachedHostAlive = isAlive
            attachedLaunch = launch
        }
    }

    internal fun detachHost(token: Any, isChangingConfigurations: Boolean = false) {
        val toFail: CompletableDeferred<Map<String, Boolean>>?
        synchronized(launcherLock) {
            if (attachedHostToken?.get() !== token) return
            attachedHostToken = null
            attachedHostAlive = null
            attachedLaunch = null
            if (isChangingConfigurations) {
                toFail = null
            } else {
                toFail = pendingDeferred
                pendingDeferred = null
            }
        }
        toFail?.completeExceptionally(
            PermissionCoordinatorException(
                kind = PermissionFailureKind.CANCELLED,
                message = "Foreground Activity detached while permission request was pending",
            )
        )
    }

    fun onPermissionsResult(results: Map<String, Boolean>) {
        val deferred = synchronized(launcherLock) {
            val d = pendingDeferred
            pendingDeferred = null
            d
        }
        deferred?.complete(results)
    }

    fun checkPermission(permission: String): Boolean {
        if (permission.isBlank()) {
            throw PermissionCoordinatorException(
                kind = PermissionFailureKind.INVALID_ARGS,
                message = "Permission name must not be blank",
            )
        }
        return permissionChecker(appContext, permission)
    }

    fun checkMultiple(permissions: List<String>): Map<String, Boolean> {
        if (permissions.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, Boolean>(permissions.size)
        for (perm in permissions) {
            out[perm] = checkPermission(perm)
        }
        return out
    }

    suspend fun requestPermission(
        permission: String,
        isCancelled: () -> Boolean = { false },
    ): Boolean {
        if (permission.isBlank()) {
            throw PermissionCoordinatorException(
                kind = PermissionFailureKind.INVALID_ARGS,
                message = "Permission name must not be blank",
            )
        }
        val results = requestMultiple(listOf(permission), isCancelled)
        return results[permission] == true
    }

    suspend fun requestMultiple(
        permissions: List<String>,
        isCancelled: () -> Boolean = { false },
    ): Map<String, Boolean> {
        if (permissions.isEmpty()) return emptyMap()
        for (perm in permissions) {
            if (perm.isBlank()) {
                throw PermissionCoordinatorException(
                    kind = PermissionFailureKind.INVALID_ARGS,
                    message = "Permission name must not be blank",
                )
            }
        }
        if (isCancelled()) {
            throw PermissionCoordinatorException(
                kind = PermissionFailureKind.CANCELLED,
                message = "Bridge session is closed",
            )
        }

        val initial = checkMultiple(permissions)
        if (initial.values.all { it }) {
            return initial
        }

        return requestMutex.withLock {
            if (isCancelled()) {
                throw PermissionCoordinatorException(
                    kind = PermissionFailureKind.CANCELLED,
                    message = "Bridge session is closed",
                )
            }
            val current = checkMultiple(permissions)
            val missing = current.filterValues { !it }.keys.toTypedArray()
            if (missing.isEmpty()) {
                return@withLock current
            }

            val deferred = CompletableDeferred<Map<String, Boolean>>()
            val launchFn = synchronized(launcherLock) {
                val alive = attachedHostAlive
                val launch = attachedLaunch
                if (attachedHostToken?.get() == null || alive == null || launch == null || !alive()) {
                    throw PermissionCoordinatorException(
                        kind = PermissionFailureKind.UNSUPPORTED,
                        message = "Cannot request runtime permission without an active foreground Activity",
                    )
                }
                pendingDeferred = deferred
                launch
            }

            try {
                withContext(mainDispatcherProvider()) {
                    if (isCancelled()) {
                        throw PermissionCoordinatorException(
                            kind = PermissionFailureKind.CANCELLED,
                            message = "Bridge session is closed",
                        )
                    }
                    launchFn(missing)
                }
                val callbackResult = deferred.await()
                permissions.associateWith { perm ->
                    callbackResult[perm] == true || checkPermission(perm)
                }
            } catch (ce: CancellationException) {
                clearPending(deferred)
                throw ce
            } catch (t: Throwable) {
                clearPending(deferred)
                throw t
            }
        }
    }

    private fun clearPending(deferred: CompletableDeferred<Map<String, Boolean>>) {
        synchronized(launcherLock) {
            if (pendingDeferred === deferred) {
                pendingDeferred = null
            }
        }
    }
}
