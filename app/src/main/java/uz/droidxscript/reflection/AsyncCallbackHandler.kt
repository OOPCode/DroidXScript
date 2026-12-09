package uz.droidxscript.reflection

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

/**
 * Receives invocations of session-scoped Java callback interface proxies.
 */
fun interface CallbackEventSink {
    fun onCallbackEvent(
        sessionId: String,
        callbackId: String,
        methodName: String,
        args: JSONArray,
    )
}

/**
 * Handles coroutine dispatch onto background or UI threads, cancellation checks, and bounded
 * session-scoped listener `Proxy` creation and cleanup.
 */
class AsyncCallbackHandler(
    private val accessController: AccessController,
    private val objectManager: ObjectManager,
    private val typeConverter: TypeConverter = TypeConverter(objectManager, accessController),
    private val workerDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mainDispatcherProvider: () -> CoroutineDispatcher = { Dispatchers.Main.immediate },
    val maxCallbacksPerSession: Int = DEFAULT_MAX_CALLBACKS_PER_SESSION,
) {
    private data class CallbackRegistration(
        val id: String,
        val active: AtomicBoolean,
    )

    private val nextCallbackSeq = AtomicLong(0L)
    private val sessionCallbacks = ConcurrentHashMap<String, MutableList<CallbackRegistration>>()

    /**
     * Dispatches [block] onto either the UI thread ([mainThread] = true) or the background worker
     * dispatcher, honoring cancellation before and after thread switch.
     */
    suspend fun <T> dispatch(
        mainThread: Boolean,
        isCancelled: () -> Boolean,
        block: () -> T,
    ): T {
        checkNotCancelled(isCancelled)
        val dispatcher = if (mainThread) mainDispatcherProvider() else workerDispatcher
        return withContext(dispatcher) {
            coroutineContext.ensureActive()
            checkNotCancelled(isCancelled)
            block()
        }
    }

    /**
     * Creates a session-scoped `java.lang.reflect.Proxy` implementing [interfaceClass] (which must be
     * allowlisted by [AccessController]) and registers it as a native handle under [sessionId].
     */
    fun createCallbackProxy(
        sessionId: String,
        interfaceClass: Class<*>,
        eventSink: CallbackEventSink,
        isCancelled: () -> Boolean = { false },
    ): NativeHandleDescriptor {
        checkNotCancelled(isCancelled)
        accessController.checkListenerInterface(interfaceClass)

        val registrations = sessionCallbacks.computeIfAbsent(sessionId) { mutableListOf() }
        val callbackId = "cb-${nextCallbackSeq.incrementAndGet()}"
        val activeFlag = AtomicBoolean(true)
        val registration = CallbackRegistration(id = callbackId, active = activeFlag)

        synchronized(registrations) {
            registrations.removeAll { !it.active.get() }
            if (registrations.size >= maxCallbacksPerSession) {
                throw ReflectionException(
                    ReflectionErrorCode.RESOURCE_LIMIT_EXCEEDED,
                    "Callback registration limit ($maxCallbacksPerSession) exceeded for session '$sessionId'",
                )
            }
            registrations.add(registration)
        }

        val proxy = try {
            val loader = interfaceClass.classLoader ?: AsyncCallbackHandler::class.java.classLoader
            Proxy.newProxyInstance(loader, arrayOf(interfaceClass)) { proxyInstance, method, rawArgs ->
                handleProxyInvocation(
                    sessionId = sessionId,
                    callbackId = callbackId,
                    activeFlag = activeFlag,
                    isCancelled = isCancelled,
                    proxyInstance = proxyInstance,
                    method = method,
                    rawArgs = rawArgs,
                    eventSink = eventSink,
                )
            }
        } catch (t: Throwable) {
            activeFlag.set(false)
            synchronized(registrations) {
                registrations.remove(registration)
            }
            throw ReflectionException(
                ReflectionErrorCode.INVOCATION_ERROR,
                "Failed creating callback proxy for ${interfaceClass.name}: ${t.message}",
                t,
            )
        }

        return try {
            objectManager.register(sessionId, proxy, ownedCloseable = false)
        } catch (t: Throwable) {
            activeFlag.set(false)
            synchronized(registrations) {
                registrations.remove(registration)
            }
            throw t
        }
    }

    fun activeCallbackCount(sessionId: String): Int {
        val list = sessionCallbacks[sessionId] ?: return 0
        synchronized(list) {
            return list.count { it.active.get() }
        }
    }

    fun releaseSession(sessionId: String) {
        val list = sessionCallbacks.remove(sessionId) ?: return
        synchronized(list) {
            for (reg in list) {
                reg.active.set(false)
            }
            list.clear()
        }
    }

    fun releaseAllSessions() {
        val keys = sessionCallbacks.keys.toList()
        for (key in keys) {
            releaseSession(key)
        }
    }

    private fun handleProxyInvocation(
        sessionId: String,
        callbackId: String,
        activeFlag: AtomicBoolean,
        isCancelled: () -> Boolean,
        proxyInstance: Any,
        method: Method,
        rawArgs: Array<Any?>?,
        eventSink: CallbackEventSink,
    ): Any? {
        if (method.declaringClass == Any::class.java) {
            return when (method.name) {
                "hashCode" -> System.identityHashCode(proxyInstance)
                "equals" -> proxyInstance === rawArgs?.firstOrNull()
                "toString" -> "DroidXCallbackProxy#$callbackId"
                else -> null
            }
        }

        if (activeFlag.get() && !isCancelled()) {
            val jsonArgs = JSONArray()
            if (rawArgs != null) {
                for (arg in rawArgs) {
                    val converted = runCatching { typeConverter.toJs(sessionId, arg) }
                        .getOrElse { arg?.toString() ?: org.json.JSONObject.NULL }
                    jsonArgs.put(converted)
                }
            }
            if (activeFlag.get() && !isCancelled()) {
                runCatching {
                    eventSink.onCallbackEvent(
                        sessionId = sessionId,
                        callbackId = callbackId,
                        methodName = method.name,
                        args = jsonArgs,
                    )
                }
            }
        }

        return defaultReturnValue(method.returnType)
    }

    private fun defaultReturnValue(returnType: Class<*>): Any? {
        if (!returnType.isPrimitive || returnType == java.lang.Void.TYPE) return null
        return when (returnType) {
            java.lang.Boolean.TYPE -> false
            java.lang.Byte.TYPE -> 0.toByte()
            java.lang.Short.TYPE -> 0.toShort()
            java.lang.Integer.TYPE -> 0
            java.lang.Long.TYPE -> 0L
            java.lang.Float.TYPE -> 0f
            java.lang.Double.TYPE -> 0.0
            java.lang.Character.TYPE -> '\u0000'
            else -> null
        }
    }

    private fun checkNotCancelled(isCancelled: () -> Boolean) {
        if (isCancelled()) {
            throw ReflectionException(
                ReflectionErrorCode.CANCELLED,
                "Reflection call cancelled because session is closed",
            )
        }
    }

    companion object {
        const val DEFAULT_MAX_CALLBACKS_PER_SESSION = 64
    }
}
