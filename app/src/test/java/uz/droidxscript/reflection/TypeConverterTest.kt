package uz.droidxscript.reflection

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TypeConverterTest {

    enum class SampleMode { FAST, ACCURATE }

    class CustomBox(val label: String)

    private val policy = ReflectionPolicy.default().copy(
        allowedClasses = ReflectionPolicy.DEFAULT_ALLOWED_CLASSES + CustomBox::class.java.name,
    )
    private val accessController = AccessController(policy)
    private val objectManager = ObjectManager()
    private val converter = TypeConverter(objectManager, accessController, maxCollectionSize = 5)

    @Test
    fun toJs_convertsPrimitivesEnumsCharSequencesMapsAndNestedHandleLists() {
        val session = "conv-1"

        assertEquals(JSONObject.NULL, converter.toJs(session, null))
        assertEquals(JSONObject.NULL, converter.toJs(session, Unit))
        assertEquals(true, converter.toJs(session, true))
        assertEquals("text", converter.toJs(session, StringBuilder("text")))
        assertEquals("FAST", converter.toJs(session, SampleMode.FAST))
        assertEquals(42, converter.toJs(session, 42))
        assertEquals(2.5, converter.toJs(session, 2.5f) as Double, 0.0001)

        // Collections/arrays wrap nested JVM objects as session handles
        val boxList = listOf(CustomBox("first"), CustomBox("second"))
        val jsonArray = converter.toJs(session, boxList) as JSONArray
        assertEquals(2, jsonArray.length())
        val h0 = jsonArray.getJSONObject(0)
        assertTrue(h0.getString("__droidxHandle").startsWith("h-"))
        assertEquals(CustomBox::class.java.name, h0.getString("className"))

        // Maps with String keys convert recursively
        val nestedMap = mapOf(
            "mode" to SampleMode.ACCURATE,
            "box" to CustomBox("inside-map"),
        )
        val jsonObj = converter.toJs(session, nestedMap) as JSONObject
        assertEquals("ACCURATE", jsonObj.getString("mode"))
        assertEquals(
            CustomBox::class.java.name,
            jsonObj.getJSONObject("box").getString("className"),
        )
    }

    @Test
    fun toJs_rejectsNonFiniteNumbersAndOversizedCollections() {
        val session = "conv-2"

        val nanErr = runCatching { converter.toJs(session, Double.NaN) }.exceptionOrNull()
        assertTrue(nanErr is ReflectionException)
        assertEquals(ReflectionErrorCode.INVOCATION_ERROR, (nanErr as ReflectionException).code)

        val infErr = runCatching { converter.toJs(session, Float.POSITIVE_INFINITY) }.exceptionOrNull()
        assertTrue(infErr is ReflectionException)
        assertEquals(ReflectionErrorCode.INVOCATION_ERROR, (infErr as ReflectionException).code)

        val sizeErr = runCatching { converter.toJs(session, listOf(1, 2, 3, 4, 5, 6)) }.exceptionOrNull()
        assertTrue(sizeErr is ReflectionException)
        assertEquals(ReflectionErrorCode.RESOURCE_LIMIT_EXCEEDED, (sizeErr as ReflectionException).code)
    }

    @Test
    fun unwrapAndConvertArguments_resolvesHandlesTypedHintsAndRejectsInvalidHandles() {
        val session = "conv-3"
        val box = CustomBox("payload")
        val descriptor = objectManager.register(session, box)

        val decoded = converter.unwrapArgument(session, descriptor.toJson())
        val converted = converter.convertArgument(session, decoded, CustomBox::class.java)
        assertTrue(converted === box)

        // Nested array of handle references resolves to CustomBox[]
        val arrayArg = converter.unwrapArgument(
            session,
            JSONArray().put(descriptor.toJson()),
        )
        val convertedArray = converter.convertArgument(session, arrayArg, Array<CustomBox>::class.java)
        assertTrue(convertedArray is Array<*>)
        assertEquals(1, (convertedArray as Array<*>).size)
        assertTrue(convertedArray[0] === box)

        // Invalid or foreign handle fails with HANDLE_NOT_FOUND
        val badHandleErr = runCatching {
            converter.unwrapArgument(session, JSONObject().put("__droidxHandle", "h-does-not-exist"))
        }.exceptionOrNull()
        assertTrue(badHandleErr is ReflectionException)
        assertEquals(ReflectionErrorCode.HANDLE_NOT_FOUND, (badHandleErr as ReflectionException).code)

        // Handle from another session is rejected
        val otherHandle = objectManager.register("other-session", box)
        val crossSessionErr = runCatching {
            converter.unwrapArgument(session, otherHandle.toJson())
        }.exceptionOrNull()
        assertTrue(crossSessionErr is ReflectionException)
        assertEquals(ReflectionErrorCode.HANDLE_NOT_FOUND, (crossSessionErr as ReflectionException).code)
    }

    @Test
    fun largeByteArrayToJs_returnsNativeHandle_whileSmallByteArrayReturnsJsonArray() {
        val objectManager = ObjectManager()
        val converter = TypeConverter(objectManager, AccessController(), maxCollectionSize = 8)
        val session = "sess-bytes"

        val small = converter.toJs(session, byteArrayOf(1, 2, 3))
        assertTrue(small is JSONArray)
        assertEquals(3, (small as JSONArray).length())

        val largeBytes = ByteArray(16) { it.toByte() }
        val large = converter.toJs(session, largeBytes)
        assertTrue(large is JSONObject)
        val handleObj = large as JSONObject
        val handleId = handleObj.getString(NativeHandleDescriptor.HANDLE_KEY)
        assertEquals("[B", handleObj.getString(NativeHandleDescriptor.CLASS_NAME_KEY))
        assertTrue(objectManager.requireHandle(session, handleId) === largeBytes)
    }

    @Test
    fun typedHintByteArray_enforcesMaxByteArraySize() {
        val objectManager = ObjectManager()
        val converter = TypeConverter(objectManager, AccessController())
        val session = "sess-bytes-limit"

        val oversizedBase64 = converter.encodeBase64(ByteArray(TypeConverter.MAX_BYTE_ARRAY_SIZE + 1))
        val b64Err = runCatching {
            converter.unwrapArgument(
                session,
                JSONObject().put("__type", "byte[]").put("value", oversizedBase64),
            )
        }.exceptionOrNull()
        assertTrue(b64Err is ReflectionException)
        assertEquals(ReflectionErrorCode.RESOURCE_LIMIT_EXCEEDED, (b64Err as ReflectionException).code)

        val oversizedJsonArray = JSONArray()
        for (i in 0..TypeConverter.MAX_BYTE_ARRAY_SIZE) {
            oversizedJsonArray.put(0)
        }
        val arrErr = runCatching {
            converter.unwrapArgument(
                session,
                JSONObject().put("__type", "bytes").put("value", oversizedJsonArray),
            )
        }.exceptionOrNull()
        assertTrue(arrErr is ReflectionException)
        assertEquals(ReflectionErrorCode.RESOURCE_LIMIT_EXCEEDED, (arrErr as ReflectionException).code)
    }
}
