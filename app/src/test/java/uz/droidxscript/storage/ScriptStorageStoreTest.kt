package uz.droidxscript.storage

import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ScriptStorageStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun typedJsonRoundTrip_andMissingVsNull() = runTest {
        val baseDir = tempFolder.newFolder("files")
        val store = ScriptStorageStore(baseDir)

        store.set("main", "str", "hello")
        store.set("main", "int", 42)
        store.set("main", "float", 3.25)
        store.set("main", "bool", true)
        store.set("main", "nil", JSONObject.NULL)
        store.set("main", "arr", JSONArray().put(1).put("two").put(false))
        store.set("main", "obj", JSONObject().put("nested", JSONObject().put("k", "v")))

        assertEquals(StorageGetResult.NotFound, store.get("main", "doesNotExist"))
        assertEquals(StorageGetResult.Found("hello"), store.get("main", "str"))
        assertEquals(42, (store.get("main", "int") as StorageGetResult.Found).value)
        assertEquals(3.25, ((store.get("main", "float") as StorageGetResult.Found).value as Number).toDouble(), 0.0001)
        assertEquals(true, (store.get("main", "bool") as StorageGetResult.Found).value)
        assertEquals(JSONObject.NULL, (store.get("main", "nil") as StorageGetResult.Found).value)

        val arr = (store.get("main", "arr") as StorageGetResult.Found).value as JSONArray
        assertEquals(3, arr.length())
        assertEquals("two", arr.getString(1))

        val obj = (store.get("main", "obj") as StorageGetResult.Found).value as JSONObject
        assertEquals("v", obj.getJSONObject("nested").getString("k"))

        // Verify persistence across fresh store instance
        val reloadedStore = ScriptStorageStore(baseDir)
        assertEquals(StorageGetResult.Found("hello"), reloadedStore.get("main", "str"))
        assertEquals(JSONObject.NULL, (reloadedStore.get("main", "nil") as StorageGetResult.Found).value)
    }

    @Test
    fun isolationAndClearAndRemove() = runTest {
        val baseDir = tempFolder.newFolder("files")
        val store = ScriptStorageStore(baseDir)

        store.set("script-a", "token", "alpha")
        store.set("script-a", "extra", 1)
        store.set("script-b", "token", "beta")

        assertEquals(StorageGetResult.Found("alpha"), store.get("script-a", "token"))
        assertEquals(StorageGetResult.Found("beta"), store.get("script-b", "token"))

        store.clear("script-a")
        assertEquals(StorageGetResult.NotFound, store.get("script-a", "token"))
        assertEquals(emptyList<String>(), store.keys("script-a"))
        assertEquals(StorageGetResult.Found("beta"), store.get("script-b", "token"))

        assertTrue(store.remove("script-b", "token"))
        assertFalse(store.remove("script-b", "token"))
        assertFalse(File(baseDir, "${ScriptStorageStore.STORAGE_DIR_NAME}/script-b.json").exists())
    }

    @Test
    fun specialObjectPropertyKeys_areStoredSafely() = runTest {
        val baseDir = tempFolder.newFolder("files")
        val store = ScriptStorageStore(baseDir)

        store.set("main", "__proto__", JSONObject().put("safe", true))
        store.set("main", "constructor", "ctor-value")
        store.set("main", "prototype", 99)
        store.set("main", "hasOwnProperty", false)

        val protoVal = (store.get("main", "__proto__") as StorageGetResult.Found).value as JSONObject
        assertTrue(protoVal.getBoolean("safe"))
        assertEquals(StorageGetResult.Found("ctor-value"), store.get("main", "constructor"))
        assertEquals(StorageGetResult.Found(99), store.get("main", "prototype"))
        assertEquals(StorageGetResult.Found(false), store.get("main", "hasOwnProperty"))
        assertEquals(
            listOf("__proto__", "constructor", "hasOwnProperty", "prototype"),
            store.keys("main"),
        )
    }

    @Test
    fun quotasUseUtf8BytesAndNeverCorruptExistingData() = runTest {
        val baseDir = tempFolder.newFolder("files")
        val store = ScriptStorageStore(baseDir)

        store.set("main", "anchor", "intact")

        // 65 x 'é' = 65 chars (< 128) but 130 UTF-8 bytes (> 128 byte limit)
        val tooLongKey = "é".repeat(65)
        val exactMaxKey = "é".repeat(64) // 128 UTF-8 bytes
        store.set("main", exactMaxKey, "ok")
        assertEquals(StorageGetResult.Found("ok"), store.get("main", exactMaxKey))

        val keyFailure = runCatching { store.set("main", tooLongKey, "x") }.exceptionOrNull()
        assertTrue(keyFailure is StorageInvalidArgumentException)

        // 33,000 x 'é' = 33,000 chars (< 65,536 chars), but > 66,000 UTF-8 bytes (> 64 KiB)
        val multiByteValue = "é".repeat(33_000)
        val valueQuotaFailure = runCatching {
            store.set("main", "anchor", multiByteValue)
        }.exceptionOrNull()
        assertTrue("Expected StorageQuotaExceededException, got $valueQuotaFailure", valueQuotaFailure is StorageQuotaExceededException)

        // Pre-existing anchor value must remain untouched
        assertEquals(StorageGetResult.Found("intact"), store.get("main", "anchor"))
        assertFalse(File(baseDir, "${ScriptStorageStore.STORAGE_DIR_NAME}/main.json.tmp").exists())
    }

    @Test
    fun keyCountAndTotalUtf8Quota_preserveExistingData() = runTest {
        val baseDir = tempFolder.newFolder("files")
        val store = ScriptStorageStore(baseDir)

        // Fill up to MAX_KEYS_PER_SCRIPT (256)
        for (i in 0 until ScriptStorageStore.MAX_KEYS_PER_SCRIPT) {
            store.set("keys-test", "k_$i", i)
        }
        assertEquals(ScriptStorageStore.MAX_KEYS_PER_SCRIPT, store.keys("keys-test").size)

        // Updating existing key must still succeed at capacity
        store.set("keys-test", "k_0", 999)
        assertEquals(999, (store.get("keys-test", "k_0") as StorageGetResult.Found).value)

        // Adding a 257th key must fail without corrupting existing data
        val countErr = runCatching { store.set("keys-test", "k_extra", 1) }.exceptionOrNull()
        assertTrue(countErr is StorageQuotaExceededException)
        assertEquals(ScriptStorageStore.MAX_KEYS_PER_SCRIPT, store.keys("keys-test").size)

        // Total UTF-8 byte quota test (512 KiB)
        val chunk = "x".repeat(60 * 1024)
        for (i in 0 until 8) {
            store.set("size-test", "big_$i", chunk)
        }
        val totalErr = runCatching { store.set("size-test", "big_8", chunk) }.exceptionOrNull()
        assertTrue("Expected total quota failure, got $totalErr", totalErr is StorageQuotaExceededException)
        assertEquals(StorageGetResult.Found(chunk), store.get("size-test", "big_0"))
        assertEquals(8, store.keys("size-test").size)
    }

    @Test
    fun deleteTombstoneAndCancelledGuard_preventRecreationOrMutation() = runTest {
        val baseDir = tempFolder.newFolder("files")
        val store = ScriptStorageStore(baseDir)

        store.set("temp-script", "a", 1)
        val cancelledResult = runCatching {
            store.set("temp-script", "a", 2, isAllowed = { false })
        }.exceptionOrNull()
        assertTrue(cancelledResult is StorageAccessDeniedException)
        assertEquals(1, (store.get("temp-script", "a") as StorageGetResult.Found).value)

        store.deleteStorage("temp-script")
        val storageFile = File(baseDir, "${ScriptStorageStore.STORAGE_DIR_NAME}/temp-script.json")
        assertFalse(storageFile.exists())

        val postDeleteSet = runCatching { store.set("temp-script", "reborn", "nope") }.exceptionOrNull()
        assertTrue(postDeleteSet is StorageAccessDeniedException)
        assertFalse(storageFile.exists())

        val postDeleteGet = runCatching { store.get("temp-script", "a") }.exceptionOrNull()
        assertTrue(postDeleteGet is StorageAccessDeniedException)
    }

    @Test
    fun invalidScriptIdsAndNonFiniteNumbers_areRejected() = runTest {
        val baseDir = tempFolder.newFolder("files")
        val store = ScriptStorageStore(baseDir)

        val badId = runCatching { store.set("../escape", "k", 1) }.exceptionOrNull()
        assertTrue(badId is StorageInvalidArgumentException)

        val nanErr = runCatching { store.set("main", "k", Double.NaN) }.exceptionOrNull()
        assertTrue(nanErr is StorageInvalidArgumentException)

        val infErr = runCatching { store.set("main", "k", Double.POSITIVE_INFINITY) }.exceptionOrNull()
        assertTrue(infErr is StorageInvalidArgumentException)
    }
}
