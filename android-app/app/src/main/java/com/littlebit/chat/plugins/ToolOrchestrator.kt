package com.littlebit.chat.plugins

import com.littlebit.chat.character.MiniJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds

/**
 * Bounded, schema-validated tool orchestration (T46).
 *
 * The model may only *request* a tool by emitting a JSON object. This class is
 * the sole place where such a request becomes an execution:
 *
 *  - the request must parse as one strict JSON object (no trailing text, no
 *    truncation, see [MiniJson.parse]);
 *  - the tool must be registered in [ToolSpec] form, and its arguments must
 *    match the declared schema exactly (unknown keys, wrong types and missing
 *    required keys are rejected, never coerced);
 *  - sensitive tools additionally need an explicit approval from the user,
 *    obtained through [ToolApprover]; a model-written "approved" flag is ignored;
 *  - the whole turn is capped by steps, wall-clock time and cancellation.
 *
 * Tool results are *data*: they are clamped with [ToolCallBudget.clampResult]
 * and returned in a separate [Trace] record. Nothing in the model's output
 * is treated as the result of a tool. Pure Kotlin, no Android types.
 */
object ToolOrchestrator {

    /** Largest number of tool steps (executed or refused) in one turn. */
    const val MAX_STEPS = 4

    /** Wall-clock budget for one turn's tool work, in milliseconds. */
    const val TURN_TIMEOUT_MS = 10_000L

    /** Largest model-emitted request accepted, in characters. */
    const val MAX_REQUEST_CHARS = 1_024

    /** Parameter kinds a tool may declare. Anything else is rejected at validation. */
    enum class Kind { STRING, NUMBER, BOOLEAN }

    /** One declared argument. [maxLength] applies to strings only. */
    data class Param(
        val name: String,
        val kind: Kind,
        val required: Boolean = true,
        val maxLength: Int = ToolCallBudget.MAX_INPUT_CHARS,
    )

    /**
     * Static description of a tool. [sensitive] tools touch user data or the
     * outside world and always require approval before running.
     */
    data class ToolSpec(
        val id: String,
        val params: List<Param>,
        val sensitive: Boolean = false,
    )

    /** A validated, typed argument set; the only input a tool receives. */
    class Args internal constructor(private val values: Map<String, Any>) {
        fun string(name: String): String = values[name] as String
        fun number(name: String): Double = values[name] as Double
        fun boolean(name: String): Boolean = values[name] as Boolean
        fun has(name: String): Boolean = values.containsKey(name)
    }

    /**
     * Registration: spec plus implementation. The implementation must be
     * side-effect free unless [ToolSpec.sensitive].
     */
    data class Tool(val spec: ToolSpec, val run: suspend (Args) -> String)

    /** Asks the user to approve one sensitive call. Returns true only on explicit consent. */
    fun interface ToolApprover {
        suspend fun approve(tool: ToolSpec, args: Map<String, Any>): Boolean
    }

    /** Why a step did not run. The text is shown to the user verbatim. */
    enum class Refusal(val message: String) {
        MALFORMED("Tool request: it is not a complete JSON object."),
        TOO_LARGE("Tool request: it is too long (limit $MAX_REQUEST_CHARS characters)."),
        UNKNOWN_TOOL("Tool request: that tool is not available."),
        BAD_ARGUMENTS("Tool request: the arguments do not match the tool's schema."),
        NOT_APPROVED("Tool request: the user did not approve this action."),
        STEP_LIMIT("Tool request: this turn already used $MAX_STEPS tool steps."),
        TIMEOUT("Tool request: the tool took too long and was stopped."),
        FAILED("Tool request: the tool failed."),
    }

    /** One step's record. [Step.Ran.result] is clamped data, never model text. */
    sealed interface Step {
        val toolId: String?

        data class Ran(override val toolId: String, val result: String) : Step
        data class Refused(
            override val toolId: String?,
            val refusal: Refusal,
            val cause: Throwable? = null,
        ) : Step
    }

    /** Outcome of a whole turn. */
    data class Trace(val steps: List<Step>, val cancelled: Boolean)

    /** Tools available to the chat. The calculator is pure and not sensitive. */
    val builtinTools: Map<String, Tool> = mapOf(
        "calculator" to Tool(
            ToolSpec("calculator", listOf(Param("expression", Kind.STRING))),
            { args -> evaluateArithmetic(args.string("expression")) },
        ),
    )

    /**
     * Parses and validates a model-emitted request, without running anything.
     * Returns the tool id and typed args, or the refusal to report.
     */
    sealed interface Parsed {
        data class Ok(val toolId: String, val args: Args, val raw: Map<String, Any>) : Parsed
        data class Bad(val refusal: Refusal, val toolId: String?) : Parsed
    }

    fun parseRequest(request: String, tools: Map<String, Tool>): Parsed {
        if (request.length > MAX_REQUEST_CHARS) return Parsed.Bad(Refusal.TOO_LARGE, null)
        val obj = MiniJson.parse(request.trim(), rejectDuplicateKeys = true) as? Map<*, *>
            ?: return Parsed.Bad(Refusal.MALFORMED, null)
        if (obj.keys != setOf("tool", "args")) return Parsed.Bad(Refusal.MALFORMED, null)
        val id = obj["tool"] as? String ?: return Parsed.Bad(Refusal.MALFORMED, null)
        val tool = tools[id] ?: return Parsed.Bad(Refusal.UNKNOWN_TOOL, id)
        val argsObj = obj["args"] as? Map<*, *> ?: return Parsed.Bad(Refusal.BAD_ARGUMENTS, id)
        val values = validate(tool.spec, argsObj) ?: return Parsed.Bad(Refusal.BAD_ARGUMENTS, id)
        return Parsed.Ok(id, Args(values), values)
    }

    /**
     * Checks [args] against [spec]. Unknown keys, missing required keys, wrong
     * kinds, overlong strings and non-finite numbers all fail. Returns the
     * typed values, or null on any violation.
     */
    internal fun validate(spec: ToolSpec, args: Map<*, *>): Map<String, Any>? {
        val declared = spec.params.associateBy { it.name }
        if (args.keys.any { it !is String || it !in declared }) return null
        val out = LinkedHashMap<String, Any>()
        for (param in spec.params) {
            val raw = args[param.name]
            if (raw == null) {
                if (param.required || args.containsKey(param.name)) return null
                continue
            }
            val typed: Any = when (param.kind) {
                Kind.STRING -> (raw as? String)?.takeIf { it.length <= param.maxLength } ?: return null
                Kind.BOOLEAN -> raw as? Boolean ?: return null
                Kind.NUMBER -> (raw as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: return null
            }
            out[param.name] = typed
        }
        return out
    }

    /**
     * Runs the model's requests for one turn in order. Stops at [MAX_STEPS],
     * at [TURN_TIMEOUT_MS] overall, or when [isCancelled] reports true (checked
     * before every step, a safe boundary). A step that throws
     * [CancellationException] propagates; any other failure becomes a refusal.
     */
    suspend fun runTurn(
        requests: List<String>,
        tools: Map<String, Tool>,
        approver: ToolApprover,
        isCancelled: () -> Boolean = { false },
    ): Trace {
        val steps = ArrayList<Step>()
        var cancelled = false
        val completed = withTimeoutOrNull(TURN_TIMEOUT_MS.milliseconds) {
            for (request in requests) {
                if (isCancelled()) { cancelled = true; break }
                if (steps.size >= MAX_STEPS) { steps += Step.Refused(null, Refusal.STEP_LIMIT); break }
                steps += runStep(request, tools, approver)
            }
            true
        }
        if (completed == null) steps += Step.Refused(null, Refusal.TIMEOUT)
        return Trace(steps, cancelled)
    }

    private suspend fun runStep(
        request: String,
        tools: Map<String, Tool>,
        approver: ToolApprover,
    ): Step {
        val parsed = parseRequest(request, tools)
        if (parsed is Parsed.Bad) return Step.Refused(parsed.toolId, parsed.refusal)
        parsed as Parsed.Ok
        val tool = tools.getValue(parsed.toolId)
        if (tool.spec.sensitive && !approver.approve(tool.spec, parsed.raw)) {
            return Step.Refused(tool.spec.id, Refusal.NOT_APPROVED)
        }
        return try {
            Step.Ran(tool.spec.id, ToolCallBudget.clampResult(tool.run(parsed.args)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Step.Refused(tool.spec.id, Refusal.FAILED, e)
        }
    }
}
