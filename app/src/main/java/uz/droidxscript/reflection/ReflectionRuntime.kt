package uz.droidxscript.reflection

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.json.JSONArray

/**
 * Facade coordinating the Reflection-based Android API Runtime subsystem cleanly decoupled from
 * `JavaScriptIsolate`, `DroidXBridge`, `RuntimeManager`, and UI components.
 */
class ReflectionRuntime(
    private val appContext: Context? = null,
    policy: ReflectionPolicy = ReflectionPolicy.default(),
    private val activityProvider: () -> Activity? = { null },
    workerDispatcher: CoroutineDispatcher = Dispatchers.IO,
    mainDispatcherProvider: () -> CoroutineDispatcher = { Dispatchers.Main.immediate },
    maxHandlesPerSession: Int = ObjectManager.DEFAULT_MAX_HANDLES_PER_SESSION,
    maxCollectionSize: Int = TypeConverter.DEFAULT_MAX_COLLECTION_SIZE,
    maxCallbacksPerSession: Int = AsyncCallbackHandler.DEFAULT_MAX_CALLBACKS_PER_SESSION,
) {
    val accessController = AccessController(policy)
    val policy: ReflectionPolicy
        get() = accessController.policy
    val accessMode: ReflectionAccessMode
        get() = accessController.policy.mode

    fun setAccessMode(mode: ReflectionAccessMode) {
        accessController.setMode(mode)
    }
    val objectManager = ObjectManager(maxHandlesPerSession)
    val classResolver = ClassResolver(accessController)
    val typeConverter = TypeConverter(objectManager, accessController, maxCollectionSize)
    val methodResolver = MethodResolver(accessController, typeConverter)
    val asyncCallbackHandler = AsyncCallbackHandler(
        accessController = accessController,
        objectManager = objectManager,
        typeConverter = typeConverter,
        workerDispatcher = workerDispatcher,
        mainDispatcherProvider = mainDispatcherProvider,
        maxCallbacksPerSession = maxCallbacksPerSession,
    )
    private val invocationEngine = InvocationEngine(
        accessController = accessController,
        classResolver = classResolver,
        methodResolver = methodResolver,
        objectManager = objectManager,
        typeConverter = typeConverter,
    )

    private val safeContextWrapper: Context? by lazy {
        appContext?.applicationContext?.let { ctx ->
            ContextWrapper(ctx)
        }
    }

    fun beginSession(sessionId: String) {
        objectManager.beginSession(sessionId)
    }

    fun releaseSession(sessionId: String) {
        asyncCallbackHandler.releaseSession(sessionId)
        objectManager.releaseSession(sessionId)
    }

    fun releaseAllSessions() {
        asyncCallbackHandler.releaseAllSessions()
        objectManager.releaseAllSessions()
    }

    fun shutdown() {
        releaseAllSessions()
    }

    suspend fun getContext(requestContext: ReflectionRequestContext): NativeHandleDescriptor {
        val ctx = if (policy.mode == ReflectionAccessMode.FULL_HOST_ACCESS) {
            appContext?.applicationContext
        } else {
            safeContextWrapper
        } ?: throw ReflectionException(
            ReflectionErrorCode.INTERNAL_ERROR,
            "Application Context is unavailable",
        )
        return asyncCallbackHandler.dispatch(mainThread = false, isCancelled = requestContext.isCancelled) {
            objectManager.register(requestContext.sessionId, ctx, ownedCloseable = false)
        }
    }

    suspend fun getActivity(requestContext: ReflectionRequestContext): NativeHandleDescriptor {
        return asyncCallbackHandler.dispatch(mainThread = false, isCancelled = requestContext.isCancelled) {
            val activity = activityProvider() ?: throw ReflectionException(
                ReflectionErrorCode.INVOCATION_ERROR,
                "No active foreground Activity is currently available",
            )
            accessController.checkReturnInstance(activity)
            objectManager.register(requestContext.sessionId, activity, ownedCloseable = false)
        }
    }

    suspend fun getSystemService(
        requestContext: ReflectionRequestContext,
        serviceName: String,
        mainThread: Boolean = false,
    ): NativeHandleDescriptor {
        accessController.checkSystemService(serviceName)
        val baseContext = appContext?.applicationContext ?: throw ReflectionException(
            ReflectionErrorCode.INTERNAL_ERROR,
            "Application Context is unavailable",
        )
        return asyncCallbackHandler.dispatch(mainThread = mainThread, isCancelled = requestContext.isCancelled) {
            val service = try {
                baseContext.getSystemService(serviceName)
            } catch (se: SecurityException) {
                throw ReflectionException(
                    ReflectionErrorCode.PERMISSION_DENIED,
                    "Permission denied for system service '$serviceName': ${se.message}",
                    se,
                )
            } catch (t: Throwable) {
                throw ReflectionException(
                    ReflectionErrorCode.INVOCATION_ERROR,
                    "Failed getting system service '$serviceName': ${t.message}",
                    t,
                )
            } ?: throw ReflectionException(
                ReflectionErrorCode.INVOCATION_ERROR,
                "System service '$serviceName' is unavailable on this device",
            )

            accessController.checkReturnInstance(service)
            objectManager.register(requestContext.sessionId, service, ownedCloseable = false)
        }
    }

    suspend fun newInstance(
        requestContext: ReflectionRequestContext,
        className: String,
        args: JSONArray = JSONArray(),
        mainThread: Boolean = false,
    ): NativeHandleDescriptor {
        val decodedArgs = typeConverter.unwrapArguments(requestContext.sessionId, args)
        return asyncCallbackHandler.dispatch(mainThread = mainThread, isCancelled = requestContext.isCancelled) {
            invocationEngine.newInstance(requestContext.sessionId, className, decodedArgs)
        }
    }

    suspend fun invokeStatic(
        requestContext: ReflectionRequestContext,
        className: String,
        methodName: String,
        args: JSONArray = JSONArray(),
        mainThread: Boolean = false,
    ): Any {
        val decodedArgs = typeConverter.unwrapArguments(requestContext.sessionId, args)
        return asyncCallbackHandler.dispatch(mainThread = mainThread, isCancelled = requestContext.isCancelled) {
            invocationEngine.invokeStatic(requestContext.sessionId, className, methodName, decodedArgs)
        }
    }

    suspend fun invoke(
        requestContext: ReflectionRequestContext,
        handleId: String,
        methodName: String,
        args: JSONArray = JSONArray(),
        mainThread: Boolean = false,
    ): Any {
        // Validate handle eagerly so cancelled/invalid handles fail promptly before dispatching
        objectManager.requireHandle(requestContext.sessionId, handleId)
        val decodedArgs = typeConverter.unwrapArguments(requestContext.sessionId, args)
        return asyncCallbackHandler.dispatch(mainThread = mainThread, isCancelled = requestContext.isCancelled) {
            invocationEngine.invokeInstance(requestContext.sessionId, handleId, methodName, decodedArgs)
        }
    }

    suspend fun getStaticField(
        requestContext: ReflectionRequestContext,
        className: String,
        fieldName: String,
    ): Any {
        return asyncCallbackHandler.dispatch(mainThread = false, isCancelled = requestContext.isCancelled) {
            invocationEngine.getStaticField(requestContext.sessionId, className, fieldName)
        }
    }

    suspend fun getField(
        requestContext: ReflectionRequestContext,
        handleId: String,
        fieldName: String,
    ): Any {
        objectManager.requireHandle(requestContext.sessionId, handleId)
        return asyncCallbackHandler.dispatch(mainThread = false, isCancelled = requestContext.isCancelled) {
            invocationEngine.getInstanceField(requestContext.sessionId, handleId, fieldName)
        }
    }

    suspend fun setStaticField(
        requestContext: ReflectionRequestContext,
        className: String,
        fieldName: String,
        rawValue: Any?,
        mainThread: Boolean = false,
    ) {
        val decodedValue = typeConverter.unwrapArgument(requestContext.sessionId, rawValue)
        asyncCallbackHandler.dispatch(mainThread = mainThread, isCancelled = requestContext.isCancelled) {
            invocationEngine.setStaticField(requestContext.sessionId, className, fieldName, decodedValue)
        }
    }

    suspend fun setField(
        requestContext: ReflectionRequestContext,
        handleId: String,
        fieldName: String,
        rawValue: Any?,
        mainThread: Boolean = false,
    ) {
        objectManager.requireHandle(requestContext.sessionId, handleId)
        val decodedValue = typeConverter.unwrapArgument(requestContext.sessionId, rawValue)
        asyncCallbackHandler.dispatch(mainThread = mainThread, isCancelled = requestContext.isCancelled) {
            invocationEngine.setInstanceField(requestContext.sessionId, handleId, fieldName, decodedValue)
        }
    }

    suspend fun newArray(
        requestContext: ReflectionRequestContext,
        componentClassName: String,
        length: Int? = null,
        values: JSONArray? = null,
        base64: String? = null,
    ): NativeHandleDescriptor {
        return asyncCallbackHandler.dispatch(mainThread = false, isCancelled = requestContext.isCancelled) {
            invocationEngine.newArray(
                sessionId = requestContext.sessionId,
                componentClassName = componentClassName,
                length = length,
                values = values,
                base64 = base64,
            )
        }
    }

    suspend fun arrayLength(requestContext: ReflectionRequestContext, handleId: String): Int {
        objectManager.requireHandle(requestContext.sessionId, handleId)
        return asyncCallbackHandler.dispatch(mainThread = false, isCancelled = requestContext.isCancelled) {
            invocationEngine.arrayLength(requestContext.sessionId, handleId)
        }
    }

    suspend fun arrayGet(requestContext: ReflectionRequestContext, handleId: String, index: Int): Any {
        objectManager.requireHandle(requestContext.sessionId, handleId)
        return asyncCallbackHandler.dispatch(mainThread = false, isCancelled = requestContext.isCancelled) {
            invocationEngine.arrayGet(requestContext.sessionId, handleId, index)
        }
    }

    suspend fun arraySet(
        requestContext: ReflectionRequestContext,
        handleId: String,
        index: Int,
        rawValue: Any?,
    ) {
        objectManager.requireHandle(requestContext.sessionId, handleId)
        val decodedValue = typeConverter.unwrapArgument(requestContext.sessionId, rawValue)
        asyncCallbackHandler.dispatch(mainThread = false, isCancelled = requestContext.isCancelled) {
            invocationEngine.arraySet(requestContext.sessionId, handleId, index, decodedValue)
        }
    }

    suspend fun arrayToBase64(requestContext: ReflectionRequestContext, handleId: String): String {
        objectManager.requireHandle(requestContext.sessionId, handleId)
        return asyncCallbackHandler.dispatch(mainThread = false, isCancelled = requestContext.isCancelled) {
            invocationEngine.arrayToBase64(requestContext.sessionId, handleId)
        }
    }

    fun releaseHandle(requestContext: ReflectionRequestContext, handleId: String): Boolean {
        asyncCallbackHandler.releaseByHandleId(requestContext.sessionId, handleId)
        return objectManager.releaseHandle(requestContext.sessionId, handleId)
    }

    fun releaseAllHandles(requestContext: ReflectionRequestContext): Int {
        asyncCallbackHandler.releaseSession(requestContext.sessionId)
        return objectManager.releaseAllHandles(requestContext.sessionId)
    }

    suspend fun describeHandle(requestContext: ReflectionRequestContext, handleId: String): HandleDescription {
        objectManager.requireHandle(requestContext.sessionId, handleId)
        return asyncCallbackHandler.dispatch(mainThread = false, isCancelled = requestContext.isCancelled) {
            val instance = objectManager.requireHandle(requestContext.sessionId, handleId)
            val (methods, fields) = methodResolver.describeMembers(instance.javaClass)
            HandleDescription(
                handleId = handleId,
                className = instance.javaClass.name,
                methods = methods,
                fields = fields,
            )
        }
    }

    suspend fun describeClass(requestContext: ReflectionRequestContext, className: String): HandleDescription {
        return asyncCallbackHandler.dispatch(mainThread = false, isCancelled = requestContext.isCancelled) {
            val clazz = classResolver.resolve(className)
            val (methods, fields) = methodResolver.describeMembers(clazz)
            HandleDescription(
                handleId = null,
                className = clazz.name,
                methods = methods,
                fields = fields,
            )
        }
    }

    fun createCallbackProxy(
        requestContext: ReflectionRequestContext,
        interfaceClassName: String,
        eventSink: CallbackEventSink,
    ): CallbackHandleDescriptor {
        val iface = classResolver.resolveListenerInterface(interfaceClassName)
        return asyncCallbackHandler.createCallbackProxy(
            sessionId = requestContext.sessionId,
            interfaceClass = iface,
            eventSink = eventSink,
            isCancelled = requestContext.isCancelled,
        )
    }

    fun createBroadcastReceiver(
        requestContext: ReflectionRequestContext,
        eventSink: CallbackEventSink,
    ): CallbackHandleDescriptor {
        return AndroidCallbackAdapters.createBroadcastReceiver(
            sessionId = requestContext.sessionId,
            asyncCallbackHandler = asyncCallbackHandler,
            eventSink = eventSink,
            isCancelled = requestContext.isCancelled,
        )
    }

    fun createNetworkCallback(
        requestContext: ReflectionRequestContext,
        eventSink: CallbackEventSink,
    ): CallbackHandleDescriptor {
        return AndroidCallbackAdapters.createNetworkCallback(
            sessionId = requestContext.sessionId,
            asyncCallbackHandler = asyncCallbackHandler,
            eventSink = eventSink,
            isCancelled = requestContext.isCancelled,
        )
    }
}
