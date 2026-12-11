package uz.droidxscript.reflection

import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReflectionIntrospectionAndStatsTest {

    @Test
    fun inspectClass_returnsConstructorsMethodsAndFields_andTracksSessionStats() = runTest {
        val rt = ReflectionRuntime()
        rt.beginSession("s-inspect", ReflectionPolicy.strict())
        try {
            val statsBefore = rt.getSessionStats("s-inspect")
            assertEquals(ReflectionAccessMode.STRICT, statsBefore.accessMode)
            assertEquals(0, statsBefore.activeHandles)

            val ctx = ReflectionRequestContext("s-inspect")
            val desc = rt.inspectClass(ctx, "java.lang.StringBuilder")
            assertEquals("java.lang.StringBuilder", desc.className)
            assertTrue(desc.constructors.isNotEmpty())
            assertTrue(desc.methods.any { it.name == "append" })

            // STRICT blocks non-allowlisted Runtime
            val blocked = runCatching { rt.inspectClass(ctx, "java.lang.Runtime") }
            assertTrue(blocked.isFailure)

            // Handle tracking updates activeHandles stat
            val sb = rt.newInstance(ctx, "java.lang.StringBuilder", JSONArray().put("hi"))
            assertEquals(1, rt.getSessionStats("s-inspect").activeHandles)
            val viaHandle = rt.inspectHandle(ctx, sb.handleId)
            assertEquals(sb.handleId, viaHandle.handleId)
            assertEquals("java.lang.StringBuilder", viaHandle.className)
        } finally {
            rt.releaseSession("s-inspect")
        }
    }

    @Test
    fun typeConverter_convertsJsonArrayToJavaSet() {
        val ac = AccessController(ReflectionPolicy.fullHostAccess())
        val om = ObjectManager()
        val tc = TypeConverter(om, ac)

        val arr = JSONArray().put("a").put("b").put("a")
        val decoded = tc.unwrapArgument("s-set", arr)
        val score = tc.scoreMatch(decoded, java.util.Set::class.java, "s-set")
        assertTrue(score != null && score < 20)

        val converted = tc.convertArgument("s-set", decoded, java.util.Set::class.java) as Set<*>
        assertEquals(setOf("a", "b"), converted)
    }
}
