package uz.droidxscript.platform

import android.content.Context
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

enum class UiFailureKind {
    INVALID_ARGS,
    UNSUPPORTED,
    CANCELLED,
}

class UiCoordinatorException(
    val kind: UiFailureKind,
    override val message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

sealed class ScriptUiDialog {
    abstract val id: String
    abstract val sessionId: String
    abstract val title: String
    abstract val message: String

    data class Alert(
        override val id: String,
        override val sessionId: String,
        override val title: String,
        override val message: String,
    ) : ScriptUiDialog()

    data class Confirm(
        override val id: String,
        override val sessionId: String,
        override val title: String,
        override val message: String,
    ) : ScriptUiDialog()

    data class Prompt(
        override val id: String,
        override val sessionId: String,
        override val title: String,
        override val message: String,
        val defaultValue: String,
    ) : ScriptUiDialog()
}

/**
 * Coordinates script-triggered UI interactions (`toast`, `alert`, `confirm`, `prompt`)
 * cleanly decoupled from `RuntimeManager` and `ReflectionRuntime`.
 */
class UiCoordinator(
    private val appContext: Context?,
    private val hasForegroundActivity: () -> Boolean = { false },
    private val mainDispatcherProvider: () -> CoroutineDispatcher = { Dispatchers.Main.immediate },
    private val toastShower: (Context, String, Boolean) -> Unit = { ctx, msg, long ->
        Toast.makeText(ctx, msg, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    },
) {
    private val dialogMutex = Mutex()
    private val stateLock = Any()
    private val nextDialogSeq = AtomicLong(0L)

    private val _activeDialog = MutableStateFlow<ScriptUiDialog?>(null)
    val activeDialog: StateFlow<ScriptUiDialog?> = _activeDialog.asStateFlow()

    private var pendingDeferred: CompletableDeferred<Any?>? = null
    private var pendingDialogId: String? = null
    private var pendingSessionId: String? = null

    suspend fun toast(
        message: String,
        long: Boolean,
        isCancelled: () -> Boolean = { false },
    ) {
        if (isCancelled()) {
            throw UiCoordinatorException(UiFailureKind.CANCELLED, "Bridge session is closed")
        }
        val ctx = appContext ?: throw UiCoordinatorException(
            UiFailureKind.UNSUPPORTED,
            "Application Context is unavailable for Toast",
        )
        withContext(mainDispatcherProvider()) {
            if (isCancelled()) {
                throw UiCoordinatorException(UiFailureKind.CANCELLED, "Bridge session is closed")
            }
            toastShower(ctx, message, long)
        }
    }

    suspend fun alert(
        sessionId: String,
        title: String,
        message: String,
        isCancelled: () -> Boolean = { false },
    ) {
        showDialog(
            sessionId = sessionId,
            isCancelled = isCancelled,
        ) { id ->
            ScriptUiDialog.Alert(id = id, sessionId = sessionId, title = title, message = message)
        }
    }

    suspend fun confirm(
        sessionId: String,
        title: String,
        message: String,
        isCancelled: () -> Boolean = { false },
    ): Boolean {
        val result = showDialog(
            sessionId = sessionId,
            isCancelled = isCancelled,
        ) { id ->
            ScriptUiDialog.Confirm(id = id, sessionId = sessionId, title = title, message = message)
        }
        return result as? Boolean ?: false
    }

    suspend fun prompt(
        sessionId: String,
        title: String,
        message: String,
        defaultValue: String,
        isCancelled: () -> Boolean = { false },
    ): String? {
        val result = showDialog(
            sessionId = sessionId,
            isCancelled = isCancelled,
        ) { id ->
            ScriptUiDialog.Prompt(
                id = id,
                sessionId = sessionId,
                title = title,
                message = message,
                defaultValue = defaultValue,
            )
        }
        return result as? String
    }

    fun submitAlertOk(dialogId: String) {
        completePending(dialogId, Unit)
    }

    fun submitConfirm(dialogId: String, confirmed: Boolean) {
        completePending(dialogId, confirmed)
    }

    fun submitPrompt(dialogId: String, value: String?) {
        completePending(dialogId, value)
    }

    fun cancelSession(sessionId: String) {
        val toCancel: CompletableDeferred<Any?>?
        synchronized(stateLock) {
            if (pendingSessionId != sessionId) return
            toCancel = pendingDeferred
            pendingDeferred = null
            pendingDialogId = null
            pendingSessionId = null
            _activeDialog.value = null
        }
        toCancel?.completeExceptionally(
            UiCoordinatorException(UiFailureKind.CANCELLED, "Dialog cancelled because script session closed")
        )
    }

    fun detachActivity(isChangingConfigurations: Boolean = false) {
        if (isChangingConfigurations) {
            return
        }
        val toCancel: CompletableDeferred<Any?>?
        synchronized(stateLock) {
            toCancel = pendingDeferred
            pendingDeferred = null
            pendingDialogId = null
            pendingSessionId = null
            _activeDialog.value = null
        }
        toCancel?.completeExceptionally(
            UiCoordinatorException(UiFailureKind.CANCELLED, "Foreground Activity detached while UI dialog was pending")
        )
    }

    private suspend fun showDialog(
        sessionId: String,
        isCancelled: () -> Boolean,
        factory: (String) -> ScriptUiDialog,
    ): Any? {
        if (isCancelled()) {
            throw UiCoordinatorException(UiFailureKind.CANCELLED, "Bridge session is closed")
        }
        return dialogMutex.withLock {
            if (isCancelled()) {
                throw UiCoordinatorException(UiFailureKind.CANCELLED, "Bridge session is closed")
            }
            if (!hasForegroundActivity()) {
                throw UiCoordinatorException(
                    UiFailureKind.UNSUPPORTED,
                    "UI dialogs require an active foreground Activity",
                )
            }
            val dialogId = "dlg-${nextDialogSeq.incrementAndGet()}"
            val dialog = factory(dialogId)
            val deferred = CompletableDeferred<Any?>()
            synchronized(stateLock) {
                pendingDialogId = dialogId
                pendingSessionId = sessionId
                pendingDeferred = deferred
                _activeDialog.value = dialog
            }
            try {
                deferred.await()
            } catch (ce: CancellationException) {
                clearIfMatching(dialogId)
                throw ce
            } catch (t: Throwable) {
                clearIfMatching(dialogId)
                throw t
            }
        }
    }

    private fun completePending(dialogId: String, result: Any?) {
        val deferred = synchronized(stateLock) {
            if (pendingDialogId != dialogId) return
            val d = pendingDeferred
            pendingDeferred = null
            pendingDialogId = null
            pendingSessionId = null
            _activeDialog.value = null
            d
        }
        deferred?.complete(result)
    }

    private fun clearIfMatching(dialogId: String) {
        synchronized(stateLock) {
            if (pendingDialogId == dialogId) {
                pendingDeferred = null
                pendingDialogId = null
                pendingSessionId = null
                _activeDialog.value = null
            }
        }
    }
}
