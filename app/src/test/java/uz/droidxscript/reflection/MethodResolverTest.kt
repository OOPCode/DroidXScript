package uz.droidxscript.reflection

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MethodResolverTest {

    interface PublicGreeting {
        fun greet(target: String): String
    }

    private class PackagePrivateGreetingImpl : PublicGreeting {
        override fun greet(target: String): String = "Hello, $target!"
    }

    class OverloadTarget {
        fun pick(v: Int): String = "int:$v"
        fun pick(v: Long): String = "long:$v"
        fun pick(v: Double): String = "double:$v"

        fun onlyLong(v: Long): String = "onlyLong:$v"
        fun onlyDouble(v: Double): String = "onlyDouble:$v"

        fun nullableHierarchy(s: String): String = "string:$s"
        fun nullableHierarchy(cs: CharSequence): String = "charseq:$cs"

        fun ambiguous(s: String): String = "string:$s"
        fun ambiguous(n: Int?): String = "int:$n"

        fun sumVarArgs(prefix: String, vararg nums: Int): String = "$prefix:${nums.sum()}"

        companion object {
            @JvmStatic
            fun createPrivateGreeting(): PublicGreeting = PackagePrivateGreetingImpl()
        }
    }

    private val policy = ReflectionPolicy.default().copy(
        allowedClasses = ReflectionPolicy.DEFAULT_ALLOWED_CLASSES + setOf(
            OverloadTarget::class.java.name,
            PublicGreeting::class.java.name,
        ),
        allowSubclassFallbackForAndroidFramework = true,
    )
    private val accessController = AccessController(policy)
    private val objectManager = ObjectManager()
    private val typeConverter = TypeConverter(objectManager, accessController)
    private val resolver = MethodResolver(accessController, typeConverter)

    @Test
    fun exactAndWideningAndTypeHintOverloads_resolveDeterministically() {
        val session = "s1"
        val target = OverloadTarget()

        // Int -> int exact match beats long and double
        val exactInt = resolver.resolveMethod(
            session,
            target.javaClass,
            "pick",
            typeConverter.unwrapArguments(session, JSONArray().put(42)),
            isStatic = false,
        )
        assertEquals("int:42", exactInt.method.invoke(target, *exactInt.args))

        // Large Long -> long exact match
        val exactLong = resolver.resolveMethod(
            session,
            target.javaClass,
            "pick",
            typeConverter.unwrapArguments(session, JSONArray().put(3_000_000_000L)),
            isStatic = false,
        )
        assertEquals("long:3000000000", exactLong.method.invoke(target, *exactLong.args))

        // Explicit __type hint selects long over int even for small integer
        val hintedLong = resolver.resolveMethod(
            session,
            target.javaClass,
            "pick",
            typeConverter.unwrapArguments(
                session,
                JSONArray().put(JSONObject().put("__type", "long").put("value", 42)),
            ),
            isStatic = false,
        )
        assertEquals("long:42", hintedLong.method.invoke(target, *hintedLong.args))

        // Decimal (Double / BigDecimal from org.json) -> double exact match
        val decimalFromJson = JSONObject("""{"args":[1.5]}""").getJSONArray("args")
        val exactDouble = resolver.resolveMethod(
            session,
            target.javaClass,
            "pick",
            typeConverter.unwrapArguments(session, decimalFromJson),
            isStatic = false,
        )
        assertEquals("double:1.5", exactDouble.method.invoke(target, *exactDouble.args))

        // Primitive widening when only wider overload exists
        val widenedLong = resolver.resolveMethod(
            session,
            target.javaClass,
            "onlyLong",
            typeConverter.unwrapArguments(session, JSONArray().put(7)),
            isStatic = false,
        )
        assertEquals("onlyLong:7", widenedLong.method.invoke(target, *widenedLong.args))

        val widenedDouble = resolver.resolveMethod(
            session,
            target.javaClass,
            "onlyDouble",
            typeConverter.unwrapArguments(session, JSONArray().put(7)),
            isStatic = false,
        )
        assertEquals("onlyDouble:7.0", widenedDouble.method.invoke(target, *widenedDouble.args))
    }

    @Test
    fun nullSpecificity_varargs_missingMethod_andAmbiguity_behaveProperly() {
        val session = "s2"
        val targetClass = OverloadTarget::class.java

        // Null chooses String over CharSequence (more specific)
        val specificNull = resolver.resolveMethod(
            session,
            targetClass,
            "nullableHierarchy",
            typeConverter.unwrapArguments(session, JSONArray().put(JSONObject.NULL)),
            isStatic = false,
        )
        assertEquals(String::class.java, specificNull.method.parameterTypes[0])

        // Varargs packing
        val varargs = resolver.resolveMethod(
            session,
            targetClass,
            "sumVarArgs",
            typeConverter.unwrapArguments(session, JSONArray().put("total").put(10).put(20).put(5)),
            isStatic = false,
        )
        assertEquals("total:35", varargs.method.invoke(OverloadTarget(), *varargs.args))

        // Null between unrelated String and Integer is ambiguous -> INVALID_ARGS
        val ambigErr = runCatching {
            resolver.resolveMethod(
                session,
                targetClass,
                "ambiguous",
                typeConverter.unwrapArguments(session, JSONArray().put(JSONObject.NULL)),
                isStatic = false,
            )
        }.exceptionOrNull()
        assertTrue(ambigErr is ReflectionException)
        assertEquals(ReflectionErrorCode.INVALID_ARGS, (ambigErr as ReflectionException).code)
        assertTrue(ambigErr.message.contains("Ambiguous"))

        // Missing method -> METHOD_NOT_FOUND
        val missingErr = runCatching {
            resolver.resolveMethod(
                session,
                targetClass,
                "nonExistentMethod",
                emptyList(),
                isStatic = false,
            )
        }.exceptionOrNull()
        assertTrue(missingErr is ReflectionException)
        assertEquals(ReflectionErrorCode.METHOD_NOT_FOUND, (missingErr as ReflectionException).code)

        // Denylisted method -> ACCESS_DENIED rather than METHOD_NOT_FOUND
        val deniedErr = runCatching {
            resolver.resolveMethod(
                session,
                System::class.java,
                "exit",
                typeConverter.unwrapArguments(session, JSONArray().put(1)),
                isStatic = true,
            )
        }.exceptionOrNull()
        assertTrue(deniedErr is ReflectionException)
        assertEquals(ReflectionErrorCode.ACCESS_DENIED, (deniedErr as ReflectionException).code)
    }

    @Test
    fun privateSubclassOverride_resolvesViaPublicInterfaceWithoutSetAccessible() {
        val customPolicy = policy.copy(
            allowedClasses = policy.allowedClasses + PackagePrivateGreetingImpl::class.java.name,
        )
        val localAccess = AccessController(customPolicy)
        val localConverter = TypeConverter(objectManager, localAccess)
        val localResolver = MethodResolver(localAccess, localConverter)

        val impl = OverloadTarget.createPrivateGreeting()
        val resolved = localResolver.resolveMethod(
            sessionId = "s3",
            targetClass = impl.javaClass,
            methodName = "greet",
            decodedArgs = localConverter.unwrapArguments("s3", JSONArray().put("DroidX")),
            isStatic = false,
        )
        assertEquals(PublicGreeting::class.java, resolved.method.declaringClass)
        assertEquals("Hello, DroidX!", resolved.method.invoke(impl, *resolved.args))
    }
}
