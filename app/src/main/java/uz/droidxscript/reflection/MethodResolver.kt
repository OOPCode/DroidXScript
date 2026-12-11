package uz.droidxscript.reflection

import java.lang.reflect.Array as ReflectArray
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Resolves public constructors, methods, and fields with deterministic overload scoring,
 * public-ancestor resolution for package-private Android/JDK subclasses, and [AccessController] enforcement.
 */
class MethodResolver(
    private val accessController: AccessController,
    private val typeConverter: TypeConverter,
) {
    data class ResolvedConstructor(
        val constructor: Constructor<*>,
        val args: Array<Any?>,
    )

    data class ResolvedMethod(
        val method: Method,
        val args: Array<Any?>,
    )

    private data class MethodSignature(
        val name: String,
        val paramTypes: List<Class<*>>,
    )

    private data class ScoredCandidate<T>(
        val member: T,
        val parameterTypes: Array<Class<*>>,
        val score: Int,
        val isVarArgsInvocation: Boolean,
    )

    fun resolveConstructor(
        sessionId: String,
        targetClass: Class<*>,
        decodedArgs: List<TypeConverter.DecodedArg>,
    ): ResolvedConstructor {
        accessController.checkLoadedClass(targetClass)
        val rawConstructors = targetClass.constructors
        if (rawConstructors.isEmpty()) {
            throw ReflectionException(
                ReflectionErrorCode.METHOD_NOT_FOUND,
                "No public constructors found on ${targetClass.name}",
            )
        }

        val allowedConstructors = mutableListOf<Constructor<*>>()
        var deniedException: ReflectionException? = null
        for (ctor in rawConstructors) {
            try {
                accessController.checkConstructor(targetClass, ctor)
                allowedConstructors.add(ctor)
            } catch (e: ReflectionException) {
                if (e.code == ReflectionErrorCode.ACCESS_DENIED && deniedException == null) {
                    deniedException = e
                }
            }
        }
        if (allowedConstructors.isEmpty()) {
            throw deniedException ?: ReflectionException(
                ReflectionErrorCode.METHOD_NOT_FOUND,
                "No accessible public constructors found on ${targetClass.name}",
            )
        }

        val winner = selectOverload(
            candidates = allowedConstructors,
            decodedArgs = decodedArgs,
            sessionId = sessionId,
            getParams = { it.parameterTypes },
            isVarArgs = { it.isVarArgs },
            describeCandidate = { ctor ->
                "${targetClass.simpleName}(${ctor.parameterTypes.joinToString(", ") { it.simpleName }})"
            },
            notFoundLabel = "constructor on ${targetClass.name}",
        )

        val boundArgs = buildBoundArgs(
            sessionId = sessionId,
            paramTypes = winner.parameterTypes,
            decodedArgs = decodedArgs,
            isVarArgsInvocation = winner.isVarArgsInvocation,
        )
        return ResolvedConstructor(constructor = winner.member, args = boundArgs)
    }

    fun resolveMethod(
        sessionId: String,
        targetClass: Class<*>,
        methodName: String,
        decodedArgs: List<TypeConverter.DecodedArg>,
        isStatic: Boolean,
    ): ResolvedMethod {
        if (methodName.isBlank()) {
            throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Method name must not be blank")
        }
        accessController.checkMethodNameNotDenied(targetClass, methodName)

        val allPublicMethods = collectPublicAccessibleMethods(targetClass)
        val matchingName = allPublicMethods.filter { it.name == methodName }
        if (matchingName.isEmpty()) {
            throw ReflectionException(
                ReflectionErrorCode.METHOD_NOT_FOUND,
                "No public method '$methodName' found on ${targetClass.name}",
            )
        }

        val candidatesWithStaticness = matchingName.filter { Modifier.isStatic(it.modifiers) == isStatic }
        if (candidatesWithStaticness.isEmpty()) {
            val expectedKind = if (isStatic) "static" else "instance"
            throw ReflectionException(
                ReflectionErrorCode.METHOD_NOT_FOUND,
                "No public $expectedKind method '$methodName' found on ${targetClass.name}",
            )
        }

        val argRuntimeClasses = decodedArgs.map { arg ->
            when {
                arg.explicitType != null -> arg.explicitType
                arg.value != null -> arg.value.javaClass
                else -> null
            }
        }

        val allowedMethods = mutableListOf<Method>()
        var firstDenied: ReflectionException? = null
        for (method in candidatesWithStaticness) {
            try {
                accessController.checkMethod(targetClass, method, argRuntimeClasses)
                allowedMethods.add(method)
            } catch (e: ReflectionException) {
                if (e.code == ReflectionErrorCode.ACCESS_DENIED && firstDenied == null) {
                    firstDenied = e
                }
            }
        }

        if (allowedMethods.isEmpty()) {
            throw firstDenied ?: ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "Method '${targetClass.name}.$methodName' is not allowlisted",
            )
        }

        val winner = selectOverload(
            candidates = allowedMethods,
            decodedArgs = decodedArgs,
            sessionId = sessionId,
            getParams = { it.parameterTypes },
            isVarArgs = { it.isVarArgs },
            describeCandidate = { m ->
                "$methodName(${m.parameterTypes.joinToString(", ") { it.simpleName }})"
            },
            notFoundLabel = "${targetClass.name}.$methodName",
        )

        val boundArgs = buildBoundArgs(
            sessionId = sessionId,
            paramTypes = winner.parameterTypes,
            decodedArgs = decodedArgs,
            isVarArgsInvocation = winner.isVarArgsInvocation,
        )
        return ResolvedMethod(method = winner.member, args = boundArgs)
    }

    fun resolveField(
        targetClass: Class<*>,
        fieldName: String,
        isStatic: Boolean,
    ): Field {
        if (fieldName.isBlank()) {
            throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Field name must not be blank")
        }
        accessController.checkLoadedClass(targetClass)

        val fields = collectPublicAccessibleFields(targetClass).filter { it.name == fieldName }
        if (fields.isEmpty()) {
            throw ReflectionException(
                ReflectionErrorCode.METHOD_NOT_FOUND,
                "No public field '$fieldName' found on ${targetClass.name}",
            )
        }

        val field = fields.firstOrNull { Modifier.isStatic(it.modifiers) == isStatic }
            ?: throw ReflectionException(
                ReflectionErrorCode.METHOD_NOT_FOUND,
                "No public ${if (isStatic) "static" else "instance"} field '$fieldName' found on ${targetClass.name}",
            )

        accessController.checkField(targetClass, field)
        return field
    }

    fun describeMembers(targetClass: Class<*>): Pair<List<String>, List<String>> {
        accessController.checkLoadedClass(targetClass)
        val methodNames = collectPublicAccessibleMethods(targetClass)
            .filter { method ->
                runCatching { accessController.checkMethod(targetClass, method) }.isSuccess
            }
            .map { it.name }
            .distinct()
            .sorted()

        val fieldNames = collectPublicAccessibleFields(targetClass)
            .filter { field ->
                runCatching { accessController.checkField(targetClass, field) }.isSuccess
            }
            .map { it.name }
            .distinct()
            .sorted()

        return methodNames to fieldNames
    }

    fun inspectClass(targetClass: Class<*>): ClassInspection {
        accessController.checkLoadedClass(targetClass)

        val constructors = targetClass.constructors
            .filter { ctor -> runCatching { accessController.checkConstructor(targetClass, ctor) }.isSuccess }
            .map { ctor ->
                ConstructorSignatureInfo(
                    parameterTypes = ctor.parameterTypes.map { it.typeName },
                    isVarArgs = ctor.isVarArgs,
                )
            }
            .sortedBy { it.parameterTypes.joinToString(",") }

        val methods = collectPublicAccessibleMethods(targetClass)
            .filter { method -> runCatching { accessController.checkMethod(targetClass, method) }.isSuccess }
            .map { method ->
                MethodSignatureInfo(
                    name = method.name,
                    parameterTypes = method.parameterTypes.map { it.typeName },
                    returnType = method.returnType.typeName,
                    isStatic = Modifier.isStatic(method.modifiers),
                    isVarArgs = method.isVarArgs,
                )
            }
            .sortedWith(compareBy<MethodSignatureInfo> { it.name }.thenBy { it.parameterTypes.size })
            .take(MAX_INSPECT_MEMBERS)

        val fields = collectPublicAccessibleFields(targetClass)
            .filter { field -> runCatching { accessController.checkField(targetClass, field) }.isSuccess }
            .map { field ->
                FieldSignatureInfo(
                    name = field.name,
                    type = field.type.typeName,
                    isStatic = Modifier.isStatic(field.modifiers),
                    isFinal = Modifier.isFinal(field.modifiers),
                )
            }
            .sortedBy { it.name }
            .take(MAX_INSPECT_MEMBERS)

        return ClassInspection(
            handleId = null,
            className = targetClass.name,
            isInterface = targetClass.isInterface,
            isEnum = targetClass.isEnum,
            constructors = constructors,
            methods = methods,
            fields = fields,
        )
    }

    private fun <T> selectOverload(
        candidates: List<T>,
        decodedArgs: List<TypeConverter.DecodedArg>,
        sessionId: String,
        getParams: (T) -> Array<Class<*>>,
        isVarArgs: (T) -> Boolean,
        describeCandidate: (T) -> String,
        notFoundLabel: String,
    ): ScoredCandidate<T> {
        val scored = mutableListOf<ScoredCandidate<T>>()

        for (candidate in candidates) {
            val params = getParams(candidate)
            // Fixed-arity match first
            if (params.size == decodedArgs.size) {
                val fixedScore = scoreFixedArity(params, decodedArgs, sessionId)
                if (fixedScore != null) {
                    scored.add(ScoredCandidate(candidate, params, fixedScore, isVarArgsInvocation = false))
                    continue
                }
            }
            // Varargs fallback
            if (isVarArgs(candidate) && params.isNotEmpty() && decodedArgs.size >= params.size - 1) {
                val varScore = scoreVarArgs(params, decodedArgs, sessionId)
                if (varScore != null) {
                    scored.add(ScoredCandidate(candidate, params, varScore, isVarArgsInvocation = true))
                }
            }
        }

        if (scored.isEmpty()) {
            val argDesc = decodedArgs.joinToString(", ") { arg ->
                arg.explicitType?.simpleName ?: arg.value?.javaClass?.simpleName ?: "null"
            }
            throw ReflectionException(
                ReflectionErrorCode.INVALID_ARGS,
                "No matching overload for $notFoundLabel($argDesc)",
            )
        }

        val minScore = scored.minOf { it.score }
        val tied = scored.filter { it.score == minScore }
        if (tied.size == 1) {
            return tied[0]
        }

        val mostSpecific = findMostSpecificCandidate(tied)
        if (mostSpecific != null) {
            return mostSpecific
        }

        val names = tied.joinToString(", ") { describeCandidate(it.member) }
        throw ReflectionException(
            ReflectionErrorCode.INVALID_ARGS,
            "Ambiguous overload for $notFoundLabel: candidates [$names]",
        )
    }

    private fun scoreFixedArity(
        params: Array<Class<*>>,
        args: List<TypeConverter.DecodedArg>,
        sessionId: String,
    ): Int? {
        var total = 0
        for (i in params.indices) {
            val s = typeConverter.scoreMatch(args[i], params[i], sessionId) ?: return null
            total += s
        }
        return total
    }

    private fun scoreVarArgs(
        params: Array<Class<*>>,
        args: List<TypeConverter.DecodedArg>,
        sessionId: String,
    ): Int? {
        val fixedCount = params.size - 1
        var total = VARARGS_PENALTY
        for (i in 0 until fixedCount) {
            val s = typeConverter.scoreMatch(args[i], params[i], sessionId) ?: return null
            total += s
        }
        val varargComponent = params[fixedCount].componentType ?: return null
        for (i in fixedCount until args.size) {
            val s = typeConverter.scoreMatch(args[i], varargComponent, sessionId) ?: return null
            total += s
        }
        return total
    }

    private fun <T> findMostSpecificCandidate(tied: List<ScoredCandidate<T>>): ScoredCandidate<T>? {
        val dominant = mutableListOf<ScoredCandidate<T>>()
        for (candidate in tied) {
            val beatsOrMatchesAll = tied.all { other ->
                candidate === other || isAtLeastAsSpecific(candidate, other)
            }
            val strictlyBeatsSomeone = tied.any { other ->
                candidate !== other && isStrictlyMoreSpecific(candidate, other)
            }
            if (beatsOrMatchesAll && strictlyBeatsSomeone) {
                dominant.add(candidate)
            }
        }
        return dominant.singleOrNull()
    }

    private fun <T> isAtLeastAsSpecific(a: ScoredCandidate<T>, b: ScoredCandidate<T>): Boolean {
        if (a.isVarArgsInvocation != b.isVarArgsInvocation) {
            return !a.isVarArgsInvocation
        }
        if (a.parameterTypes.size != b.parameterTypes.size) return false
        for (i in a.parameterTypes.indices) {
            val pa = a.parameterTypes[i]
            val pb = b.parameterTypes[i]
            if (pa != pb && !pb.isAssignableFrom(pa)) {
                return false
            }
        }
        return true
    }

    private fun <T> isStrictlyMoreSpecific(a: ScoredCandidate<T>, b: ScoredCandidate<T>): Boolean {
        if (!isAtLeastAsSpecific(a, b)) return false
        if (a.isVarArgsInvocation != b.isVarArgsInvocation) return !a.isVarArgsInvocation
        for (i in a.parameterTypes.indices) {
            val pa = a.parameterTypes[i]
            val pb = b.parameterTypes[i]
            if (pa != pb && pb.isAssignableFrom(pa)) {
                return true
            }
        }
        return false
    }

    private fun buildBoundArgs(
        sessionId: String,
        paramTypes: Array<Class<*>>,
        decodedArgs: List<TypeConverter.DecodedArg>,
        isVarArgsInvocation: Boolean,
    ): Array<Any?> {
        if (!isVarArgsInvocation) {
            return Array(paramTypes.size) { i ->
                typeConverter.convertArgument(sessionId, decodedArgs[i], paramTypes[i])
            }
        }

        val fixedCount = paramTypes.size - 1
        val out = arrayOfNulls<Any?>(paramTypes.size)
        for (i in 0 until fixedCount) {
            out[i] = typeConverter.convertArgument(sessionId, decodedArgs[i], paramTypes[i])
        }
        val varargComponent = paramTypes[fixedCount].componentType
            ?: throw ReflectionException(ReflectionErrorCode.INTERNAL_ERROR, "Invalid varargs component type")
        val tailCount = decodedArgs.size - fixedCount
        val varargArray = ReflectArray.newInstance(varargComponent, tailCount)
        for (i in 0 until tailCount) {
            val converted = typeConverter.convertArgument(sessionId, decodedArgs[fixedCount + i], varargComponent)
            ReflectArray.set(varargArray, i, converted)
        }
        out[fixedCount] = varargArray
        return out
    }

    /**
     * Collects public methods declared on public classes or public interfaces along [targetClass]'s
     * hierarchy so virtual overrides on package-private Android/JDK classes (e.g., `Uri$StringUri`)
     * invoke cleanly via their public ancestor method without calling `setAccessible(true)`.
     */
    private fun collectPublicAccessibleMethods(targetClass: Class<*>): List<Method> {
        val seenSignatures = HashSet<MethodSignature>()
        val result = ArrayList<Method>()

        fun addFromType(type: Class<*>) {
            if (!Modifier.isPublic(type.modifiers)) return
            val methods = try {
                type.declaredMethods
            } catch (_: LinkageError) {
                return
            }
            for (method in methods) {
                if (!Modifier.isPublic(method.modifiers) || method.isBridge || method.isSynthetic) continue
                val sig = MethodSignature(method.name, method.parameterTypes.toList())
                if (seenSignatures.add(sig)) {
                    result.add(method)
                }
            }
        }

        // Walk class chain from concrete to Object first so class methods take priority over interfaces
        val classChain = ArrayList<Class<*>>()
        var cur: Class<*>? = targetClass
        while (cur != null) {
            classChain.add(cur)
            cur = cur.superclass
        }
        for (cls in classChain) {
            addFromType(cls)
        }

        // Then walk interfaces breadth-first
        val visitedInterfaces = HashSet<Class<*>>()
        val ifaceQueue = ArrayDeque<Class<*>>()
        for (cls in classChain) {
            for (iface in cls.interfaces) {
                if (visitedInterfaces.add(iface)) {
                    ifaceQueue.addLast(iface)
                }
            }
        }
        while (ifaceQueue.isNotEmpty()) {
            val iface = ifaceQueue.removeFirst()
            addFromType(iface)
            for (parent in iface.interfaces) {
                if (visitedInterfaces.add(parent)) {
                    ifaceQueue.addLast(parent)
                }
            }
        }

        return result
    }

    private fun collectPublicAccessibleFields(targetClass: Class<*>): List<Field> {
        val seenNames = HashSet<String>()
        val result = ArrayList<Field>()

        fun addFromType(type: Class<*>) {
            if (!Modifier.isPublic(type.modifiers)) return
            val fields = try {
                type.declaredFields
            } catch (_: LinkageError) {
                return
            }
            for (field in fields) {
                if (!Modifier.isPublic(field.modifiers) || field.isSynthetic) continue
                if (seenNames.add(field.name)) {
                    result.add(field)
                }
            }
        }

        val classChain = ArrayList<Class<*>>()
        var cur: Class<*>? = targetClass
        while (cur != null) {
            classChain.add(cur)
            cur = cur.superclass
        }
        for (cls in classChain) {
            addFromType(cls)
        }

        val visitedInterfaces = HashSet<Class<*>>()
        val ifaceQueue = ArrayDeque<Class<*>>()
        for (cls in classChain) {
            for (iface in cls.interfaces) {
                if (visitedInterfaces.add(iface)) {
                    ifaceQueue.addLast(iface)
                }
            }
        }
        while (ifaceQueue.isNotEmpty()) {
            val iface = ifaceQueue.removeFirst()
            addFromType(iface)
            for (parent in iface.interfaces) {
                if (visitedInterfaces.add(parent)) {
                    ifaceQueue.addLast(parent)
                }
            }
        }

        return result
    }

    companion object {
        private const val VARARGS_PENALTY = 1000
        private const val MAX_INSPECT_MEMBERS = 500
    }
}
