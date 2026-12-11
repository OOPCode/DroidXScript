package uz.droidxscript.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uz.droidxscript.runtime.ConsoleEntry
import uz.droidxscript.runtime.ConsoleLevel

class JsSyntaxHighlighterTest {

    @Test
    fun tokenizeJavaScript_identifiesKeywordsLiteralsBuiltinsStringsCommentsAndNumbers() {
        val code = """
            // line comment
            const count = 42;
            const flag = true;
            /* block
               comment */
            console.log("hello \"world\"", count);
            await droidx.http.delete(url);
        """.trimIndent()

        val tokens = tokenizeJavaScript(code)
        fun textsOf(type: JsTokenType) = tokens.filter { it.type == type }.map { code.substring(it.start, it.end) }

        assertTrue("// line comment" in textsOf(JsTokenType.COMMENT))
        assertTrue(textsOf(JsTokenType.COMMENT).any { it.startsWith("/* block") })
        assertTrue("const" in textsOf(JsTokenType.KEYWORD))
        assertTrue("await" in textsOf(JsTokenType.KEYWORD))
        // `delete` after dot `.delete` must NOT be misclassified as keyword
        assertTrue("delete" !in textsOf(JsTokenType.KEYWORD))
        assertTrue("true" in textsOf(JsTokenType.LITERAL))
        assertTrue("42" in textsOf(JsTokenType.NUMBER))
        assertTrue("console" in textsOf(JsTokenType.BUILTIN))
        assertTrue("droidx" in textsOf(JsTokenType.BUILTIN))
        assertTrue("\"hello \\\"world\\\"\"" in textsOf(JsTokenType.STRING))
    }

    @Test
    fun applyAutoIndent_preservesIndentAndIndentsAfterOpenDelimiters() {
        val old1 = "  const x = 1;"
        val new1 = "  const x = 1;\n"
        val (res1, cur1) = applyAutoIndent(old1, new1, new1.length)
        assertEquals("  const x = 1;\n  ", res1)
        assertEquals(res1.length, cur1)

        val old2 = "  if (ok) {"
        val new2 = "  if (ok) {\n"
        val (res2, cur2) = applyAutoIndent(old2, new2, new2.length)
        assertEquals("  if (ok) {\n    ", res2)
        assertEquals(res2.length, cur2)

        // Multi-char paste does not trigger single-newline auto-indent
        val paste = "a\nb\nc"
        val (res3, cur3) = applyAutoIndent("", paste, paste.length)
        assertEquals(paste, res3)
        assertEquals(paste.length, cur3)
    }

    @Test
    fun extractErrorLine_parsesStackOrLineMessageOnlyForErrors() {
        val err1 = ConsoleEntry(
            id = 1,
            level = ConsoleLevel.ERROR,
            message = "ReferenceError: x is not defined\n    at <anonymous>:14:7",
        )
        assertEquals(14, extractErrorLine(err1))

        val err2 = ConsoleEntry(id = 2, level = ConsoleLevel.ERROR, message = "SyntaxError on line 9")
        assertEquals(9, extractErrorLine(err2))

        val warn = ConsoleEntry(id = 3, level = ConsoleLevel.WARN, message = "warning at <anonymous>:5:1")
        assertNull(extractErrorLine(warn))

        val namedErr = ConsoleEntry(
            id = 4,
            level = ConsoleLevel.ERROR,
            message = "TypeError: boom\n    at utils/helper.js:12:5\n    at main.js:4:1",
        )
        assertEquals(12, extractErrorLine(namedErr, activeFilePath = "utils/helper.js"))
        assertEquals(4, extractErrorLine(namedErr, activeFilePath = "main.js"))
        assertNull(extractErrorLine(namedErr, activeFilePath = "other.js"))
    }
}
