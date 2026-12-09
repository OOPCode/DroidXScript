package uz.droidxscript.reflection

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
    val policy: ReflectionPolicy = ReflectionPolicy.default(),
    workerDispatcher: CoroutineDispatcher = Dispatchers.IO,
    mainDispatcherProvider: () -> CoroutineDispatcher = { Dispatchers.Main.immediate },
    maxHandlesPerSession: Int = ObjectManager.DEFAULT_MAX_HANDLES_PER_SESSION,
    maxCollectionSize: Int = TypeConverter.DEFAULT_MAX_COLLECTION_SIZE,
    maxCallbacksPerSession: Int = AsyncCallbackHandler.DEFAULT_MAX_CALLBACKS_PER_SESSION,
) {
    val accessController = AccessController(policy)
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
        val ctx = safeContextWrapper ?: throw ReflectionException(
            ReflectionErrorCode.INTERNAL_ERROR,
            "Application Context is unavailable",
        )
        return asyncCallbackHandler.dispatch(mainThread = false, isCancelled = requestContext.isCancelled) {
            objectManager.register(requestContext.sessionId, ctx, ownedCloseable = false)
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

    fun releaseHandle(requestContext: ReflectionRequestContext, handleId: String): Boolean {
        return objectManager.releaseHandle(requestContext.sessionId, handleId)
    }

    fun releaseAllHandles(requestContext: ReflectionRequestContext): Int {
        return objectManager.releaseAllHandles(requestContext.sessionId)
    }

    fun describeHandle(requestContext: ReflectionRequestContext, handleId: String): HandleDescription {
        val instance = objectManager.requireHandle(requestContext.sessionId, handleId)
        val (methods, fields) = methodResolver.describeMembers(instance.javaClass)
        return HandleDescription(
            handleId = handleId,
            className = instance.javaClass.name,
            methods = methods,
            fields = fields,
        )
    }

    fun describeClass(className: String): HandleDescription {
        val clazz = classResolver.resolve(className)
        val (methods, fields) = methodResolver.describeMembers(clazz)
        return HandleDescription(
            handleId = null,
            className = clazz.name,
            methods = methods,
            fields = fields,
        )
    }

    fun createCallbackProxy(
        requestContext: ReflectionRequestContext,
        interfaceClassName: String,
        eventSink: CallbackEventSink,
    ): NativeHandleDescriptor {
        val iface = classResolver.resolveListenerInterface(interfaceClassName)
        return asyncCallbackHandler.createCallbackProxy(
            sessionId = requestContext.sessionId,
            interfaceClass = iface,
            eventSink = eventSink,
            isCancelled = requestContext.isCancelled,
        )
    }
}
