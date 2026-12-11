package uz.droidxscript.reflection

import org.json.JSONArray
import org.json.JSONObject
import java.lang.reflect.Array as ReflectArray
import java.math.BigDecimal
import java.math.BigInteger
import java.util.Base64
import java.util.IdentityHashMap

/**
 * Bidirectional value converter between `org.json` / handle envelopes and JVM objects,
 * along with deterministic type compatibility scoring for [MethodResolver].
 */
class TypeConverter(
    private val objectManager: ObjectManager,
    private val accessController: AccessController,
    val maxCollectionSize: Int = DEFAULT_MAX_COLLECTION_SIZE,
) {
    data class DecodedArg(
        val raw: Any?,
        val value: Any?,
        val explicitType: Class<*>?,
        val isNull: Boolean,
    )

    fun unwrapArguments(sessionId: String, argsArray: JSONArray): List<DecodedArg> {
        val result = ArrayList<DecodedArg>(argsArray.length())
        for (i in 0 until argsArray.length()) {
            result.add(unwrapArgument(sessionId, argsArray.get(i)))
        }
        return result
    }

    fun unwrapArgument(sessionId: String, raw: Any?): DecodedArg {
        if (raw == null || raw == JSONObject.NULL) {
            return DecodedArg(raw = raw, value = null, explicitType = null, isNull = true)
        }
        if (raw is JSONObject) {
            if (raw.has(NativeHandleDescriptor.HANDLE_KEY)) {
                val handleId = raw.opt(NativeHandleDescriptor.HANDLE_KEY) as? String
                    ?: throw ReflectionException(
                        ReflectionErrorCode.INVALID_ARGS,
                        "Native handle reference must have a string '${NativeHandleDescriptor.HANDLE_KEY}'",
                    )
                val instance = objectManager.requireHandle(sessionId, handleId)
                return DecodedArg(raw = raw, value = instance, explicitType = null, isNull = false)
            }
            if (raw.has(NativeHandleDescriptor.TYPE_HINT_KEY)) {
                val typeName = raw.opt(NativeHandleDescriptor.TYPE_HINT_KEY) as? String
                    ?: throw ReflectionException(
                        ReflectionErrorCode.INVALID_ARGS,
                        "Typed hint '${NativeHandleDescriptor.TYPE_HINT_KEY}' must be a string",
                    )
                if (!raw.has(NativeHandleDescriptor.TYPE_VALUE_KEY)) {
                    throw ReflectionException(
                        ReflectionErrorCode.INVALID_ARGS,
                        "Typed hint '$typeName' requires a '${NativeHandleDescriptor.TYPE_VALUE_KEY}' field",
                    )
                }
                return decodeTypedHint(typeName, raw.get(NativeHandleDescriptor.TYPE_VALUE_KEY))
            }
        }
        return DecodedArg(raw = raw, value = raw, explicitType = null, isNull = false)
    }

    /**
     * Scores how well [arg] matches [targetType]. Lower scores are better; `null` means incompatible.
     */
    fun scoreMatch(arg: DecodedArg, targetType: Class<*>, sessionId: String = "", depth: Int = 0): Int? {
        if (depth > MAX_RECURSION_DEPTH) return null

        val explicit = arg.explicitType
        if (explicit != null) {
            if (targetType == explicit) return 0
            if (boxedType(explicit) == boxedType(targetType)) return 1
            if (targetType == java.lang.Number::class.java && Number::class.java.isAssignableFrom(boxedType(explicit))) {
                return 60
            }
            if (targetType == Any::class.java) return 90
            return scorePrimitiveWidening(explicit, targetType)
        }

        if (arg.isNull) {
            return if (targetType.isPrimitive) null else if (targetType == Any::class.java) 220 else 200
        }

        val value = arg.value ?: return if (targetType.isPrimitive) null else 200

        if (value is Boolean) {
            return when (targetType) {
                java.lang.Boolean.TYPE -> 0
                java.lang.Boolean::class.java -> 2
                Any::class.java -> 90
                else -> null
            }
        }

        if (value is String) {
            return when {
                targetType == String::class.java -> 0
                targetType == CharSequence::class.java -> 21
                targetType == Any::class.java -> 90
                targetType == java.lang.Character.TYPE || targetType == java.lang.Character::class.java -> {
                    if (value.length == 1) 40 else null
                }
                targetType.isEnum && enumConstantForName(targetType, value) != null -> 50
                else -> null
            }
        }

        if (value is Number) {
            return scoreJsonNumberMatch(value, targetType)
        }

        if (value is JSONArray) {
            if (targetType.isArray) {
                val component = targetType.componentType ?: return null
                var maxChildScore = 0
                for (i in 0 until value.length()) {
                    val elem = value.get(i)
                    val childArg = if (elem is DecodedArg) {
                        elem
                    } else {
                        unwrapArgument(sessionId, elem)
                    }
                    val score = scoreMatch(childArg, component, sessionId, depth + 1) ?: return null
                    if (score > maxChildScore) maxChildScore = score
                }
                return 10 + maxChildScore
            }
            return when {
                targetType == java.util.List::class.java || targetType == java.util.ArrayList::class.java -> 5
                targetType == java.util.Set::class.java || targetType == java.util.LinkedHashSet::class.java ||
                    targetType == java.util.HashSet::class.java -> 8
                targetType == Collection::class.java || targetType == Iterable::class.java -> 15
                targetType == Any::class.java -> 90
                else -> null
            }
        }

        if (value is JSONObject) {
            return when {
                targetType == Map::class.java || targetType == LinkedHashMap::class.java ||
                    targetType == HashMap::class.java -> 5
                targetType == Any::class.java -> 90
                else -> null
            }
        }

        // Native JVM/Android object (from handle)
        val runtimeClass = value.javaClass
        if (targetType == runtimeClass) return 0
        if (targetType.isPrimitive) {
            val unboxed = unboxedType(runtimeClass)
            if (unboxed != null) {
                if (targetType == unboxed) return 2
                scorePrimitiveWidening(unboxed, targetType)?.let { return it }
            }
            return null
        }
        if (targetType.isAssignableFrom(runtimeClass)) {
            if (targetType == Any::class.java) return 90
            return 20 + inheritanceDistance(runtimeClass, targetType)
        }
        return null
    }

    fun convertArgument(
        sessionId: String,
        arg: DecodedArg,
        targetType: Class<*>,
        depth: Int = 0,
    ): Any? {
        if (depth > MAX_RECURSION_DEPTH) {
            throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Argument nesting exceeds maximum depth ($MAX_RECURSION_DEPTH)")
        }
        if (arg.isNull) {
            if (targetType.isPrimitive) {
                throw ReflectionException(
                    ReflectionErrorCode.INVALID_ARGS,
                    "Cannot pass null to primitive parameter type '${targetType.name}'",
                )
            }
            return null
        }

        val value = arg.value
            ?: throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Invalid null argument")

        if (arg.explicitType != null) {
            return coerceExplicitTypedValue(value, arg.explicitType, targetType)
        }

        if (value is Boolean) {
            if (targetType == java.lang.Boolean.TYPE ||
                targetType == java.lang.Boolean::class.java ||
                targetType == Any::class.java
            ) {
                return value
            }
            throw incompatibleArg(value, targetType)
        }

        if (value is String) {
            return when {
                targetType == String::class.java ||
                    targetType == CharSequence::class.java ||
                    targetType == Any::class.java -> value
                (targetType == java.lang.Character.TYPE || targetType == java.lang.Character::class.java) &&
                    value.length == 1 -> value[0]
                targetType.isEnum -> enumConstantForName(targetType, value)
                    ?: throw ReflectionException(
                        ReflectionErrorCode.INVALID_ARGS,
                        "Invalid enum constant '$value' for ${targetType.name}",
                    )
                else -> throw incompatibleArg(value, targetType)
            }
        }

        if (value is Number) {
            return coerceJsonNumber(value, targetType)
        }

        if (value is JSONArray) {
            if (value.length() > maxCollectionSize) {
                throw ReflectionException(
                    ReflectionErrorCode.RESOURCE_LIMIT_EXCEEDED,
                    "Array argument length (${value.length()}) exceeds limit ($maxCollectionSize)",
                )
            }
            if (targetType.isArray) {
                val component = targetType.componentType
                    ?: throw incompatibleArg(value, targetType)
                val array = ReflectArray.newInstance(component, value.length())
                for (i in 0 until value.length()) {
                    val elemArg = unwrapArgument(sessionId, value.get(i))
                    val convertedElem = convertArgument(sessionId, elemArg, component, depth + 1)
                    ReflectArray.set(array, i, convertedElem)
                }
                return array
            }
            if (targetType.isAssignableFrom(ArrayList::class.java)) {
                val list = ArrayList<Any?>(value.length())
                for (i in 0 until value.length()) {
                    list.add(decodeGenericValue(sessionId, value.get(i), depth + 1))
                }
                return list
            }
            if (targetType.isAssignableFrom(LinkedHashSet::class.java)) {
                val set = LinkedHashSet<Any?>(value.length())
                for (i in 0 until value.length()) {
                    set.add(decodeGenericValue(sessionId, value.get(i), depth + 1))
                }
                return set
            }
            if (targetType == HashSet::class.java) {
                val set = HashSet<Any?>(value.length())
                for (i in 0 until value.length()) {
                    set.add(decodeGenericValue(sessionId, value.get(i), depth + 1))
                }
                return set
            }
            throw incompatibleArg(value, targetType)
        }

        if (value is JSONObject) {
            if (targetType.isAssignableFrom(LinkedHashMap::class.java)) {
                return decodeJsonObjectToMap(sessionId, value, depth + 1)
            }
            throw incompatibleArg(value, targetType)
        }

        // Native handle instance
        if (targetType.isInstance(value)) {
            return value
        }
        val unboxed = unboxedType(value.javaClass)
        if (unboxed != null && value is Number && (targetType.isPrimitive || Number::class.java.isAssignableFrom(targetType))) {
            return coerceJsonNumber(value, targetType)
        }
        throw incompatibleArg(value, targetType)
    }

    /**
     * Converts any JVM/Android return value or field value into a JSON value or session handle
     * descriptor. Always returns non-null (`JSONObject.NULL` for `null` / `Unit`).
     */
    fun toJs(
        sessionId: String,
        value: Any?,
        depth: Int = 0,
        visited: IdentityHashMap<Any, Boolean> = IdentityHashMap(),
    ): Any {
        if (depth > MAX_RECURSION_DEPTH) {
            throw ReflectionException(
                ReflectionErrorCode.RESOURCE_LIMIT_EXCEEDED,
                "Return value nesting exceeds maximum depth ($MAX_RECURSION_DEPTH)",
            )
        }
        if (value == null || value === Unit) {
            return JSONObject.NULL
        }
        when (value) {
            is Boolean, is String -> return value
            is Char -> return value.toString()
            is Byte, is Short, is Int, is Long -> return value
            is Float -> {
                if (!value.isFinite()) {
                    throw ReflectionException(
                        ReflectionErrorCode.INVOCATION_ERROR,
                        "Non-finite Float value ($value) cannot be converted to JSON",
                    )
                }
                return value.toDouble()
            }
            is Double -> {
                if (!value.isFinite()) {
                    throw ReflectionException(
                        ReflectionErrorCode.INVOCATION_ERROR,
                        "Non-finite Double value ($value) cannot be converted to JSON",
                    )
                }
                return value
            }
            is Number -> {
                val asDouble = value.toDouble()
                if (!asDouble.isFinite()) {
                    throw ReflectionException(
                        ReflectionErrorCode.INVOCATION_ERROR,
                        "Non-finite Number value ($value) cannot be converted to JSON",
                    )
                }
                return asDouble
            }
            is CharSequence -> return value.toString()
            is Enum<*> -> return value.name
        }

        if (value is ByteArray && value.size > maxCollectionSize) {
            accessController.checkReturnInstance(value)
            return objectManager.register(sessionId, value, ownedCloseable = false).toJson()
        }

        if (value.javaClass.isArray) {
            if (visited.containsKey(value)) {
                throw ReflectionException(ReflectionErrorCode.INVOCATION_ERROR, "Cyclic array reference cannot be serialized")
            }
            val len = ReflectArray.getLength(value)
            if (len > maxCollectionSize) {
                throw ReflectionException(
                    ReflectionErrorCode.RESOURCE_LIMIT_EXCEEDED,
                    "Returned array length ($len) exceeds maximum collection size ($maxCollectionSize)",
                )
            }
            visited[value] = true
            return try {
                val arr = JSONArray()
                for (i in 0 until len) {
                    arr.put(toJs(sessionId, ReflectArray.get(value, i), depth + 1, visited))
                }
                arr
            } finally {
                visited.remove(value)
            }
        }

        if (value is Collection<*>) {
            if (visited.containsKey(value)) {
                throw ReflectionException(ReflectionErrorCode.INVOCATION_ERROR, "Cyclic collection reference cannot be serialized")
            }
            if (value.size > maxCollectionSize) {
                throw ReflectionException(
                    ReflectionErrorCode.RESOURCE_LIMIT_EXCEEDED,
                    "Returned collection size (${value.size}) exceeds maximum collection size ($maxCollectionSize)",
                )
            }
            visited[value] = true
            return try {
                val arr = JSONArray()
                for (item in value) {
                    arr.put(toJs(sessionId, item, depth + 1, visited))
                }
                arr
            } finally {
                visited.remove(value)
            }
        }

        if (value is Map<*, *> && value.keys.all { it is String }) {
            if (visited.containsKey(value)) {
                throw ReflectionException(ReflectionErrorCode.INVOCATION_ERROR, "Cyclic map reference cannot be serialized")
            }
            if (value.size > maxCollectionSize) {
                throw ReflectionException(
                    ReflectionErrorCode.RESOURCE_LIMIT_EXCEEDED,
                    "Returned map size (${value.size}) exceeds maximum collection size ($maxCollectionSize)",
                )
            }
            visited[value] = true
            return try {
                val obj = JSONObject()
                for ((k, v) in value) {
                    val key = k as String
                    obj.put(key, toJs(sessionId, v, depth + 1, visited))
                }
                obj
            } finally {
                visited.remove(value)
            }
        }

        accessController.checkReturnInstance(value)
        return objectManager.register(sessionId, value, ownedCloseable = false).toJson()
    }

    fun encodeBase64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    fun decodeBase64(base64: String): ByteArray {
        return try {
            Base64.getDecoder().decode(base64)
        } catch (e: IllegalArgumentException) {
            throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Invalid base64 string: ${e.message}", e)
        }
    }

    private fun decodeTypedHint(typeName: String, rawVal: Any?): DecodedArg {
        val normalized = typeName.trim().lowercase()
        return when (normalized) {
            "boolean", "bool" -> {
                val b = rawVal as? Boolean
                    ?: throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Typed hint 'boolean' requires boolean value")
                DecodedArg(rawVal, b, java.lang.Boolean.TYPE, isNull = false)
            }
            "byte" -> DecodedArg(rawVal, coerceJsonNumber(requireFiniteNumber(rawVal, normalized), java.lang.Byte.TYPE), java.lang.Byte.TYPE, false)
            "short" -> DecodedArg(rawVal, coerceJsonNumber(requireFiniteNumber(rawVal, normalized), java.lang.Short.TYPE), java.lang.Short.TYPE, false)
            "int", "integer" -> DecodedArg(rawVal, coerceJsonNumber(requireFiniteNumber(rawVal, normalized), java.lang.Integer.TYPE), java.lang.Integer.TYPE, false)
            "long" -> DecodedArg(rawVal, coerceJsonNumber(requireFiniteNumber(rawVal, normalized), java.lang.Long.TYPE), java.lang.Long.TYPE, false)
            "float" -> DecodedArg(rawVal, coerceJsonNumber(requireFiniteNumber(rawVal, normalized), java.lang.Float.TYPE), java.lang.Float.TYPE, false)
            "double" -> DecodedArg(rawVal, coerceJsonNumber(requireFiniteNumber(rawVal, normalized), java.lang.Double.TYPE), java.lang.Double.TYPE, false)
            "char", "character" -> {
                val s = rawVal as? String
                if (s == null || s.length != 1) {
                    throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Typed hint 'char' requires a single-character string")
                }
                DecodedArg(rawVal, s[0], java.lang.Character.TYPE, isNull = false)
            }
            "string" -> {
                val s = rawVal as? String
                    ?: throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Typed hint 'string' requires a string value")
                DecodedArg(rawVal, s, String::class.java, isNull = false)
            }
            "byte[]", "bytes" -> {
                val bytes = when (rawVal) {
                    is String -> {
                        val decoded = decodeBase64(rawVal)
                        if (decoded.size > MAX_BYTE_ARRAY_SIZE) {
                            throw ReflectionException(
                                ReflectionErrorCode.RESOURCE_LIMIT_EXCEEDED,
                                "Byte array length (${decoded.size}) exceeds limit ($MAX_BYTE_ARRAY_SIZE)",
                            )
                        }
                        decoded
                    }
                    is JSONArray -> {
                        if (rawVal.length() > MAX_BYTE_ARRAY_SIZE) {
                            throw ReflectionException(
                                ReflectionErrorCode.RESOURCE_LIMIT_EXCEEDED,
                                "Byte array length (${rawVal.length()}) exceeds limit ($MAX_BYTE_ARRAY_SIZE)",
                            )
                        }
                        ByteArray(rawVal.length()) { idx ->
                            val elem = rawVal.get(idx) as? Number
                                ?: throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Byte array elements must be numbers")
                            val whole = exactWholeLongOrNull(elem)
                                ?: throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Byte array element '$elem' must be an integer")
                            if (whole !in -128..255) {
                                throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Byte value $whole out of range (-128..255)")
                            }
                            whole.toByte()
                        }
                    }
                    else -> throw ReflectionException(
                        ReflectionErrorCode.INVALID_ARGS,
                        "Typed hint '$typeName' requires a base64 string or byte array",
                    )
                }
                DecodedArg(rawVal, bytes, ByteArray::class.java, isNull = false)
            }
            else -> throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Unsupported __type hint: '$typeName'")
        }
    }

    private fun requireFiniteNumber(rawVal: Any?, hintName: String): Number {
        val n = rawVal as? Number
            ?: throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Typed hint '$hintName' requires a numeric value")
        if (!isFiniteNumber(n)) {
            throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Typed hint '$hintName' number must be finite")
        }
        return n
    }

    private fun coerceExplicitTypedValue(value: Any, explicitType: Class<*>, targetType: Class<*>): Any {
        if (targetType == explicitType ||
            boxedType(targetType) == boxedType(explicitType) ||
            targetType == Any::class.java ||
            targetType.isInstance(value)
        ) {
            return value
        }
        if (value is Number && scorePrimitiveWidening(explicitType, targetType) != null) {
            return coerceJsonNumber(value, targetType)
        }
        throw incompatibleArg(value, targetType)
    }

    private fun decodeGenericValue(sessionId: String, raw: Any?, depth: Int): Any? {
        if (depth > MAX_RECURSION_DEPTH) {
            throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Argument nesting exceeds maximum depth ($MAX_RECURSION_DEPTH)")
        }
        val unwrapped = unwrapArgument(sessionId, raw)
        if (unwrapped.isNull) return null
        return when (val v = unwrapped.value) {
            is JSONArray -> {
                if (v.length() > maxCollectionSize) {
                    throw ReflectionException(ReflectionErrorCode.RESOURCE_LIMIT_EXCEEDED, "Nested array exceeds limit ($maxCollectionSize)")
                }
                List(v.length()) { idx -> decodeGenericValue(sessionId, v.get(idx), depth + 1) }
            }
            is JSONObject -> decodeJsonObjectToMap(sessionId, v, depth + 1)
            is BigDecimal -> normalizeJsonNumber(v)
            is BigInteger -> normalizeJsonNumber(v)
            else -> v
        }
    }

    private fun decodeJsonObjectToMap(sessionId: String, obj: JSONObject, depth: Int): LinkedHashMap<String, Any?> {
        if (obj.length() > maxCollectionSize) {
            throw ReflectionException(
                ReflectionErrorCode.RESOURCE_LIMIT_EXCEEDED,
                "Object argument size (${obj.length()}) exceeds limit ($maxCollectionSize)",
            )
        }
        val map = LinkedHashMap<String, Any?>(obj.length())
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            map[k] = decodeGenericValue(sessionId, obj.get(k), depth + 1)
        }
        return map
    }

    private fun scoreJsonNumberMatch(value: Number, targetType: Class<*>): Int? {
        if (!isFiniteNumber(value)) return null
        val kind = classifyJsonNumber(value)
        return when (kind) {
            NumberKind.INT -> {
                val intVal = value.toInt()
                when (targetType) {
                    java.lang.Integer.TYPE -> 0
                    java.lang.Integer::class.java -> 2
                    java.lang.Long.TYPE -> 10
                    java.lang.Long::class.java -> 12
                    java.lang.Float.TYPE -> 20
                    java.lang.Float::class.java -> 22
                    java.lang.Double.TYPE -> 30
                    java.lang.Double::class.java -> 32
                    java.lang.Short.TYPE -> if (intVal in Short.MIN_VALUE..Short.MAX_VALUE) 40 else null
                    java.lang.Short::class.java -> if (intVal in Short.MIN_VALUE..Short.MAX_VALUE) 42 else null
                    java.lang.Byte.TYPE -> if (intVal in Byte.MIN_VALUE..Byte.MAX_VALUE) 45 else null
                    java.lang.Byte::class.java -> if (intVal in Byte.MIN_VALUE..Byte.MAX_VALUE) 47 else null
                    java.lang.Number::class.java -> 60
                    Any::class.java -> 90
                    else -> null
                }
            }
            NumberKind.LONG -> {
                val longVal = value.toLong()
                when (targetType) {
                    java.lang.Long.TYPE -> 0
                    java.lang.Long::class.java -> 2
                    java.lang.Float.TYPE -> 20
                    java.lang.Float::class.java -> 22
                    java.lang.Double.TYPE -> 30
                    java.lang.Double::class.java -> 32
                    java.lang.Integer.TYPE -> if (longVal in Int.MIN_VALUE..Int.MAX_VALUE) 40 else null
                    java.lang.Integer::class.java -> if (longVal in Int.MIN_VALUE..Int.MAX_VALUE) 42 else null
                    java.lang.Short.TYPE -> if (longVal in Short.MIN_VALUE..Short.MAX_VALUE) 44 else null
                    java.lang.Short::class.java -> if (longVal in Short.MIN_VALUE..Short.MAX_VALUE) 46 else null
                    java.lang.Byte.TYPE -> if (longVal in Byte.MIN_VALUE..Byte.MAX_VALUE) 48 else null
                    java.lang.Byte::class.java -> if (longVal in Byte.MIN_VALUE..Byte.MAX_VALUE) 50 else null
                    java.lang.Number::class.java -> 60
                    Any::class.java -> 90
                    else -> null
                }
            }
            NumberKind.DOUBLE -> {
                val integralVal = exactWholeLongOrNull(value)
                when (targetType) {
                    java.lang.Double.TYPE -> 0
                    java.lang.Double::class.java -> 2
                    java.lang.Float.TYPE -> 20
                    java.lang.Float::class.java -> 22
                    java.lang.Integer.TYPE -> if (integralVal != null && integralVal in Int.MIN_VALUE..Int.MAX_VALUE) 50 else null
                    java.lang.Integer::class.java -> if (integralVal != null && integralVal in Int.MIN_VALUE..Int.MAX_VALUE) 52 else null
                    java.lang.Long.TYPE -> if (integralVal != null) 54 else null
                    java.lang.Long::class.java -> if (integralVal != null) 56 else null
                    java.lang.Short.TYPE -> if (integralVal != null && integralVal in Short.MIN_VALUE..Short.MAX_VALUE) 58 else null
                    java.lang.Short::class.java -> if (integralVal != null && integralVal in Short.MIN_VALUE..Short.MAX_VALUE) 59 else null
                    java.lang.Byte.TYPE -> if (integralVal != null && integralVal in Byte.MIN_VALUE..Byte.MAX_VALUE) 60 else null
                    java.lang.Byte::class.java -> if (integralVal != null && integralVal in Byte.MIN_VALUE..Byte.MAX_VALUE) 61 else null
                    java.lang.Number::class.java -> 60
                    Any::class.java -> 90
                    else -> null
                }
            }
        }
    }

    private fun coerceJsonNumber(value: Number, targetType: Class<*>): Any {
        if (!isFiniteNumber(value)) {
            throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Numeric argument must be finite")
        }
        return when (targetType) {
            java.lang.Byte.TYPE, java.lang.Byte::class.java -> {
                val whole = exactWholeLongOrNull(value)
                if (whole == null || whole !in Byte.MIN_VALUE..Byte.MAX_VALUE) {
                    throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Value '$value' cannot be converted losslessly to byte")
                }
                whole.toByte()
            }
            java.lang.Short.TYPE, java.lang.Short::class.java -> {
                val whole = exactWholeLongOrNull(value)
                if (whole == null || whole !in Short.MIN_VALUE..Short.MAX_VALUE) {
                    throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Value '$value' cannot be converted losslessly to short")
                }
                whole.toShort()
            }
            java.lang.Integer.TYPE, java.lang.Integer::class.java -> {
                val whole = exactWholeLongOrNull(value)
                if (whole == null || whole !in Int.MIN_VALUE..Int.MAX_VALUE) {
                    throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Value '$value' cannot be converted losslessly to int")
                }
                whole.toInt()
            }
            java.lang.Long.TYPE, java.lang.Long::class.java -> {
                exactWholeLongOrNull(value)
                    ?: throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Value '$value' cannot be converted losslessly to long")
            }
            java.lang.Float.TYPE, java.lang.Float::class.java -> value.toFloat()
            java.lang.Double.TYPE, java.lang.Double::class.java -> value.toDouble()
            java.lang.Number::class.java, Any::class.java -> normalizeJsonNumber(value)
            else -> throw incompatibleArg(value, targetType)
        }
    }

    private fun scorePrimitiveWidening(from: Class<*>, to: Class<*>): Int? {
        val f = unboxedType(from) ?: from
        val t = unboxedType(to) ?: to
        val boxedPenalty = if (to.isPrimitive) 0 else 2
        return when (f) {
            java.lang.Byte.TYPE -> when (t) {
                java.lang.Short.TYPE -> 10 + boxedPenalty
                java.lang.Integer.TYPE -> 12 + boxedPenalty
                java.lang.Long.TYPE -> 14 + boxedPenalty
                java.lang.Float.TYPE -> 16 + boxedPenalty
                java.lang.Double.TYPE -> 18 + boxedPenalty
                else -> null
            }
            java.lang.Short.TYPE -> when (t) {
                java.lang.Integer.TYPE -> 10 + boxedPenalty
                java.lang.Long.TYPE -> 12 + boxedPenalty
                java.lang.Float.TYPE -> 14 + boxedPenalty
                java.lang.Double.TYPE -> 16 + boxedPenalty
                else -> null
            }
            java.lang.Character.TYPE -> when (t) {
                java.lang.Integer.TYPE -> 10 + boxedPenalty
                java.lang.Long.TYPE -> 12 + boxedPenalty
                java.lang.Float.TYPE -> 14 + boxedPenalty
                java.lang.Double.TYPE -> 16 + boxedPenalty
                else -> null
            }
            java.lang.Integer.TYPE -> when (t) {
                java.lang.Long.TYPE -> 10 + boxedPenalty
                java.lang.Float.TYPE -> 12 + boxedPenalty
                java.lang.Double.TYPE -> 14 + boxedPenalty
                else -> null
            }
            java.lang.Long.TYPE -> when (t) {
                java.lang.Float.TYPE -> 10 + boxedPenalty
                java.lang.Double.TYPE -> 12 + boxedPenalty
                else -> null
            }
            java.lang.Float.TYPE -> when (t) {
                java.lang.Double.TYPE -> 10 + boxedPenalty
                else -> null
            }
            else -> null
        }
    }

    private enum class NumberKind { INT, LONG, DOUBLE }

    private fun classifyJsonNumber(value: Number): NumberKind {
        return when (value) {
            is Byte, is Short, is Int -> NumberKind.INT
            is Long -> NumberKind.LONG
            is BigInteger -> if (value in BigInteger.valueOf(Int.MIN_VALUE.toLong())..BigInteger.valueOf(Int.MAX_VALUE.toLong())) {
                NumberKind.INT
            } else if (value in BigInteger.valueOf(Long.MIN_VALUE)..BigInteger.valueOf(Long.MAX_VALUE)) {
                NumberKind.LONG
            } else {
                NumberKind.DOUBLE
            }
            is BigDecimal -> NumberKind.DOUBLE
            is Float, is Double -> NumberKind.DOUBLE
            else -> NumberKind.DOUBLE
        }
    }

    private fun normalizeJsonNumber(value: Number): Number {
        return when (value) {
            is Byte, is Short, is Int, is Long, is Float, is Double -> value
            is BigInteger -> when {
                value in BigInteger.valueOf(Int.MIN_VALUE.toLong())..BigInteger.valueOf(Int.MAX_VALUE.toLong()) -> value.toInt()
                value in BigInteger.valueOf(Long.MIN_VALUE)..BigInteger.valueOf(Long.MAX_VALUE) -> value.toLong()
                else -> value.toDouble()
            }
            is BigDecimal -> {
                val whole = exactWholeLongOrNull(value)
                when {
                    whole != null && whole in Int.MIN_VALUE..Int.MAX_VALUE -> whole.toInt()
                    whole != null -> whole
                    else -> value.toDouble()
                }
            }
            else -> value.toDouble()
        }
    }

    private fun isFiniteNumber(n: Number): Boolean = when (n) {
        is Float -> n.isFinite()
        is Double -> n.isFinite()
        is BigDecimal -> true
        is BigInteger -> true
        else -> n.toDouble().isFinite()
    }

    private fun exactWholeLongOrNull(n: Number): Long? = when (n) {
        is Byte -> n.toLong()
        is Short -> n.toLong()
        is Int -> n.toLong()
        is Long -> n
        is BigInteger -> try {
            n.longValueExact()
        } catch (_: ArithmeticException) {
            null
        }
        is BigDecimal -> try {
            n.longValueExact()
        } catch (_: ArithmeticException) {
            null
        }
        is Float -> {
            val d = n.toDouble()
            if (d.isFinite() && d % 1.0 == 0.0 && d >= Long.MIN_VALUE.toDouble() && d <= Long.MAX_VALUE.toDouble()) {
                d.toLong()
            } else null
        }
        is Double -> {
            if (n.isFinite() && n % 1.0 == 0.0 && n >= Long.MIN_VALUE.toDouble() && n <= Long.MAX_VALUE.toDouble()) {
                n.toLong()
            } else null
        }
        else -> null
    }

    private fun enumConstantForName(enumClass: Class<*>, name: String): Any? {
        val constants = enumClass.enumConstants ?: return null
        return constants.firstOrNull { (it as Enum<*>).name == name }
    }

    private fun inheritanceDistance(sub: Class<*>, target: Class<*>): Int {
        if (sub == target) return 0
        if (!target.isInterface) {
            var dist = 0
            var cur: Class<*>? = sub
            while (cur != null && cur != target) {
                cur = cur.superclass
                dist++
            }
            return if (cur == target) dist else 50
        }
        val visited = HashSet<Class<*>>()
        val queue = ArrayDeque<Pair<Class<*>, Int>>()
        queue.add(sub to 0)
        while (queue.isNotEmpty()) {
            val (cur, d) = queue.removeFirst()
            if (!visited.add(cur)) continue
            if (cur == target) return d + 10
            cur.superclass?.let { queue.addLast(it to (d + 1)) }
            for (iface in cur.interfaces) {
                queue.addLast(iface to (d + 1))
            }
        }
        return 50
    }

    private fun boxedType(clazz: Class<*>): Class<*> = when (clazz) {
        java.lang.Boolean.TYPE -> java.lang.Boolean::class.java
        java.lang.Byte.TYPE -> java.lang.Byte::class.java
        java.lang.Short.TYPE -> java.lang.Short::class.java
        java.lang.Integer.TYPE -> java.lang.Integer::class.java
        java.lang.Long.TYPE -> java.lang.Long::class.java
        java.lang.Float.TYPE -> java.lang.Float::class.java
        java.lang.Double.TYPE -> java.lang.Double::class.java
        java.lang.Character.TYPE -> java.lang.Character::class.java
        else -> clazz
    }

    private fun unboxedType(clazz: Class<*>): Class<*>? = when (clazz) {
        java.lang.Boolean::class.java -> java.lang.Boolean.TYPE
        java.lang.Byte::class.java -> java.lang.Byte.TYPE
        java.lang.Short::class.java -> java.lang.Short.TYPE
        java.lang.Integer::class.java -> java.lang.Integer.TYPE
        java.lang.Long::class.java -> java.lang.Long.TYPE
        java.lang.Float::class.java -> java.lang.Float.TYPE
        java.lang.Double::class.java -> java.lang.Double.TYPE
        java.lang.Character::class.java -> java.lang.Character.TYPE
        else -> null
    }

    private fun incompatibleArg(value: Any, targetType: Class<*>): ReflectionException {
        return ReflectionException(
            ReflectionErrorCode.INVALID_ARGS,
            "Cannot convert '${value::class.java.simpleName}' ($value) to '${targetType.name}'",
        )
    }

    companion object {
        const val DEFAULT_MAX_COLLECTION_SIZE = 512
        const val MAX_BYTE_ARRAY_SIZE = 65_536
        const val MAX_RECURSION_DEPTH = 16
    }
}
