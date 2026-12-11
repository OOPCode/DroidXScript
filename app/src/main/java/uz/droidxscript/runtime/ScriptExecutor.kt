package uz.droidxscript.runtime

import androidx.concurrent.futures.await
import androidx.javascriptengine.EvaluationFailedException
import androidx.javascriptengine.EvaluationResultSizeLimitExceededException
import androidx.javascriptengine.IsolateTerminatedException
import androidx.javascriptengine.JavaScriptException
import androidx.javascriptengine.JavaScriptIsolate
import androidx.javascriptengine.MemoryLimitExceededException
import androidx.javascriptengine.SandboxDeadException
import kotlinx.coroutines.CancellationException
import org.json.JSONException
import org.json.JSONObject

/**
 * Executes user JavaScript inside an initialized JavaScriptIsolate and normalizes both
 * JSON-adapted return values and JavaScriptEngine exceptions into [ExecutionResult].
 */
class ScriptExecutor {

    suspend fun execute(
        isolate: JavaScriptIsolate,
        code: String,
        filename: String? = null,
    ): ExecutionResult {
        if (code.isBlank()) {
            return ExecutionResult.Success(
                hasValue = false,
                value = null,
                valueType = "undefined",
            )
        }

        return try {
            val planJson = isolate.evaluateJavaScriptAsync(
                "__droidx.prepareExecution(${JSONObject.quote(code)})"
            ).await()

            val plan = parseExecutionPlan(planJson)
            if (plan.mode == "empty") {
                return ExecutionResult.Success(
                    hasValue = false,
                    value = null,
                    valueType = "undefined",
                )
            }

            val sourceUrlComment = filename?.trim()
                ?.takeIf { it.isNotEmpty() && '\n' !in it && '\r' !in it }
                ?.let { "\n//# sourceURL=$it" }
                ?: ""

            val (scriptToRun, expectsEnvelope) = when (plan.mode) {
                "expression" -> "__droidx.adaptResult((${plan.expr}\n))$sourceUrlComment" to true
                "split" -> "${plan.prefix}\n__droidx.adaptResult((${plan.expr}\n))$sourceUrlComment" to true
                "async_expression" -> "__droidx.adaptResult((async () => (${plan.expr}\n))())$sourceUrlComment" to true
                "async_split" -> "__droidx.adaptResult((async () => {${plan.prefix}\nreturn (${plan.expr}\n);\n})())$sourceUrlComment" to true
                "async_raw" -> "__droidx.adaptResult((async () => {${code}\n})())$sourceUrlComment" to true
                else -> "$code$sourceUrlComment" to false
            }

            val rawOutput = isolate.evaluateJavaScriptAsync(scriptToRun).await()
            parseExecutionOutput(rawOutput = rawOutput, expectsEnvelope = expectsEnvelope)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: EvaluationFailedException) {
            ExecutionResult.Failure(
                errorName = "JavaScriptError",
                message = e.message?.takeIf { it.isNotBlank() } ?: "JavaScript evaluation failed",
            )
        } catch (e: EvaluationResultSizeLimitExceededException) {
            ExecutionResult.Failure(
                errorName = "ResultSizeLimitExceeded",
                message = e.message?.takeIf { it.isNotBlank() }
                    ?: "Evaluation result exceeded maximum size limit",
            )
        } catch (e: MemoryLimitExceededException) {
            ExecutionResult.Failure(
                errorName = "MemoryLimitExceeded",
                message = e.message?.takeIf { it.isNotBlank() }
                    ?: "JavaScript isolate exceeded memory limit",
            )
        } catch (e: IsolateTerminatedException) {
            ExecutionResult.Failure(
                errorName = "IsolateTerminated",
                message = e.message?.takeIf { it.isNotBlank() }
                    ?: "JavaScript execution was terminated",
            )
        } catch (e: SandboxDeadException) {
            ExecutionResult.Failure(
                errorName = "SandboxDead",
                message = e.message?.takeIf { it.isNotBlank() }
                    ?: "JavaScript sandbox crashed or disconnected",
            )
        } catch (e: JavaScriptException) {
            ExecutionResult.Failure(
                errorName = "JavaScriptException",
                message = e.message?.takeIf { it.isNotBlank() } ?: "JavaScript runtime failure",
            )
        } catch (e: IllegalStateException) {
            ExecutionResult.Failure(
                errorName = "IsolateTerminated",
                message = e.message?.takeIf { it.isNotBlank() } ?: "JavaScript isolate is closed",
            )
        }
    }

    internal data class ExecutionPlan(
        val mode: String,
        val prefix: String = "",
        val expr: String = "",
    )

    internal fun parseExecutionPlan(planJson: String): ExecutionPlan {
        if (planJson.isBlank()) return ExecutionPlan(mode = "raw")
        return try {
            val obj = JSONObject(planJson)
            val mode = obj.opt("mode") as? String ?: "raw"
            ExecutionPlan(
                mode = mode,
                prefix = obj.opt("prefix") as? String ?: "",
                expr = obj.opt("expr") as? String ?: "",
            )
        } catch (_: JSONException) {
            ExecutionPlan(mode = "raw")
        }
    }

    internal fun parseExecutionOutput(
        rawOutput: String,
        expectsEnvelope: Boolean,
    ): ExecutionResult {
        if (expectsEnvelope) {
            try {
                val json = JSONObject(rawOutput)
                if (json.optBoolean("__droidxEnvelope", false)) {
                    return if (json.optBoolean("ok", false)) {
                        val hasValue = json.optBoolean("hasValue", false)
                        val value = if (hasValue) json.opt("value") as? String else null
                        val valueType = json.opt("valueType") as? String ?: "unknown"
                        ExecutionResult.Success(
                            hasValue = hasValue,
                            value = value,
                            valueType = valueType,
                        )
                    } else {
                        ExecutionResult.Failure(
                            errorName = json.opt("errorName") as? String ?: "Error",
                            message = json.opt("errorMessage") as? String ?: "Unknown error",
                            stack = json.opt("stack") as? String,
                        )
                    }
                }
            } catch (_: JSONException) {
                // Fall through to plain output handling
            }
        }

        return if (rawOutput.isEmpty()) {
            ExecutionResult.Success(
                hasValue = false,
                value = null,
                valueType = "undefined",
            )
        } else {
            ExecutionResult.Success(
                hasValue = true,
                value = rawOutput,
                valueType = "string",
            )
        }
    }
}
