package uz.droidxscript.reflection

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uz.droidxscript.bridge.BridgeContext
import uz.droidxscript.bridge.BridgeDispatcher
import uz.droidxscript.bridge.BridgeErrorCode
import uz.droidxscript.bridge.InboundBridgeMessage
import uz.droidxscript.bridge.ReflectionBridgeModule
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

class ReflectionBridgeModuleTest {

    class SampleWidget(var label: String) : Closeable {
        @JvmField
        val publicField: String = "field:$label"

        val closed = AtomicBoolean(false)

        fun getChildBoxes(): List<SampleWidget> = listOf(SampleWidget("$label-child"))

        fun throwSecurity(): Nothing = throw SecurityException("android.permission.CAMERA required")

        fun throwCrash(): Nothing = throw IllegalStateException("Boom inside widget")

        override fun close() {
            closed.set(true)
        }

        companion object {
            @JvmField
            val VERSION_TAG: String = "v1.0"

            @JvmStatic
            fun concat(a: String, b: Int): String = "$a#$b"
        }
    }

    private fun newRuntime(testDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Default): ReflectionRuntime {
        val policy = ReflectionPolicy.default().copy(
            allowedClasses = ReflectionPolicy.DEFAULT_ALLOWED_CLASSES + SampleWidget::class.java.name,
            allowedListenerInterfaces = ReflectionPolicy.DEFAULT_ALLOWED_LISTENER_INTERFACES + Runnable::class.java.name,
        )
        return ReflectionRuntime(
            appContext = null,
            policy = policy,
            workerDispatcher = testDispatcher,
        )
    }

    @Test
    fun endToEndBridgeDispatch_handlesConstructorsStaticInstanceFieldsDescribeAndRelease() = runTest {
        val runtime = newRuntime()
        val dispatcher = BridgeDispatcher(listOf(ReflectionBridgeModule(runtime)))
        val ctx = BridgeContext(scriptId = "test-script", sessionId = "session-1")

        assertTrue("android.invoke" in dispatcher.allowedMethods())
        assertTrue("android.getSystemService" in dispatcher.allowedMethods())

        // Static call & static field
        val staticCall = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    id = "1",
                    method = "android.invokeStatic",
                    args = JSONObject()
                        .put("className", SampleWidget::class.java.name)
                        .put("method", "concat")
                        .put("args", JSONArray().put("alpha").put(9)),
                ),
                ctx,
            )
        )
        assertTrue(staticCall.getBoolean("success"))
        assertEquals("alpha#9", staticCall.getJSONObject("result").getString("value"))

        val staticField = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    id = "2",
                    method = "android.getStaticField",
                    args = JSONObject()
                        .put("className", SampleWidget::class.java.name)
                        .put("field", "VERSION_TAG"),
                ),
                ctx,
            )
        )
        assertEquals("v1.0", staticField.getJSONObject("result").getString("value"))

        // Constructor -> handle -> field read -> instance method returning handle list -> describe -> release
        val newResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    id = "3",
                    method = "android.newInstance",
                    args = JSONObject()
                        .put("className", SampleWidget::class.java.name)
                        .put("args", JSONArray().put("root")),
                ),
                ctx,
            )
        )
        assertTrue(newResp.getBoolean("success"))
        val handleId = newResp.getJSONObject("result").getString("__droidxHandle")

        val instanceField = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    id = "4",
                    method = "android.getField",
                    args = JSONObject().put("handle", handleId).put("field", "publicField"),
                ),
                ctx,
            )
        )
        assertEquals("field:root", instanceField.getJSONObject("result").getString("value"))

        val childrenResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    id = "5",
                    method = "android.invoke",
                    args = JSONObject().put("handle", handleId).put("method", "getChildBoxes"),
                ),
                ctx,
            )
        )
        val childHandle = childrenResp.getJSONObject("result")
            .getJSONArray("value")
            .getJSONObject(0)
            .getString("__droidxHandle")

        val describeResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    id = "6",
                    method = "android.describe",
                    args = JSONObject().put("handle", childHandle),
                ),
                ctx,
            )
        )
        val methods = describeResp.getJSONObject("result").getJSONArray("methods")
        val methodNames = (0 until methods.length()).map { methods.getString(it) }
        assertTrue("getChildBoxes" in methodNames)

        // ReleaseAll cleans up remaining handles
        val releaseAllResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("7", "android.releaseAll", JSONObject()),
                ctx,
            )
        )
        assertEquals(2, releaseAllResp.getJSONObject("result").getInt("releasedCount"))
        assertEquals(0, runtime.objectManager.activeHandleCount("session-1"))
    }

    @Test
    fun bridgeErrorMapping_andCancellation_andCallbackCleanup() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val runtime = newRuntime(testDispatcher)
        val dispatcher = BridgeDispatcher(listOf(ReflectionBridgeModule(runtime)))
        val ctx = BridgeContext(scriptId = "s", sessionId = "sess-err")

        // ACCESS_DENIED
        val deniedResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "e1",
                    "android.invokeStatic",
                    JSONObject().put("className", "java.lang.Runtime").put("method", "getRuntime"),
                ),
                ctx,
            )
        )
        assertFalse(deniedResp.getBoolean("success"))
        assertEquals(BridgeErrorCode.ACCESS_DENIED.name, deniedResp.getJSONObject("error").getString("code"))

        // CLASS_NOT_FOUND
        val missingClassResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "e2",
                    "android.invokeStatic",
                    JSONObject().put("className", "android.os.DoesNotExist").put("method", "foo"),
                ),
                ctx,
            )
        )
        assertEquals(BridgeErrorCode.CLASS_NOT_FOUND.name, missingClassResp.getJSONObject("error").getString("code"))

        // HANDLE_NOT_FOUND
        val missingHandleResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "e3",
                    "android.invoke",
                    JSONObject().put("handle", "h-999").put("method", "toString"),
                ),
                ctx,
            )
        )
        assertEquals(BridgeErrorCode.HANDLE_NOT_FOUND.name, missingHandleResp.getJSONObject("error").getString("code"))

        // INVALID_ARGS
        val invalidArgsResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "e4",
                    "android.invokeStatic",
                    JSONObject().put("className", "java.lang.Math").put("method", "max").put("args", "not-an-array"),
                ),
                ctx,
            )
        )
        assertEquals(BridgeErrorCode.INVALID_ARGS.name, invalidArgsResp.getJSONObject("error").getString("code"))

        // Create widget handle to test PERMISSION_DENIED and INVOCATION_ERROR unwrapping
        val widgetResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "w1",
                    "android.newInstance",
                    JSONObject().put("className", SampleWidget::class.java.name).put("args", JSONArray().put("err")),
                ),
                ctx,
            )
        )
        val widgetHandle = widgetResp.getJSONObject("result").getString("__droidxHandle")

        val permResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "e5",
                    "android.invoke",
                    JSONObject().put("handle", widgetHandle).put("method", "throwSecurity"),
                ),
                ctx,
            )
        )
        assertEquals(BridgeErrorCode.PERMISSION_DENIED.name, permResp.getJSONObject("error").getString("code"))

        val invErrResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "e6",
                    "android.invoke",
                    JSONObject().put("handle", widgetHandle).put("method", "throwCrash"),
                ),
                ctx,
            )
        )
        assertEquals(BridgeErrorCode.INVOCATION_ERROR.name, invErrResp.getJSONObject("error").getString("code"))
        assertTrue(invErrResp.getJSONObject("error").getString("message").contains("Boom inside widget"))

        // Cancellation via ReflectionRuntime directly maps to CANCELLED
        val cancelErr = runCatching {
            runtime.invokeStatic(
                ReflectionRequestContext(sessionId = "sess-cancel", isCancelled = { true }),
                className = "java.lang.Math",
                methodName = "max",
                args = JSONArray().put(1).put(2),
            )
        }.exceptionOrNull()
        assertTrue(cancelErr is ReflectionException)
        assertEquals(ReflectionErrorCode.CANCELLED, (cancelErr as ReflectionException).code)

        // Callback proxy fires when active and stops firing after releaseSession
        val events = mutableListOf<String>()
        val cbDescriptor = runtime.createCallbackProxy(
            ReflectionRequestContext(sessionId = "sess-err"),
            interfaceClassName = Runnable::class.java.name,
            eventSink = CallbackEventSink { _, callbackId, methodName, _ ->
                events.add("$callbackId:$methodName")
            },
        )
        val proxyObj = runtime.objectManager.requireHandle("sess-err", cbDescriptor.handleId) as Runnable
        proxyObj.run()
        assertEquals(1, events.size)

        runtime.releaseSession("sess-err")
        proxyObj.run()
        assertEquals("Callback proxy must stop forwarding events after session release", 1, events.size)
    }
}
