package com.littlebit.chat.ui.v4

/**
 * Credential redaction for diagnostics display and export.
 *
 * Pure Kotlin with no Android or Compose dependency, so the contract can be
 * unit-tested on a plain JVM. It runs on the whole text rather than per line:
 * a key split across a log line boundary is still a leak if it reaches a
 * screenshot, a shared file or a pasted crash report.
 *
 * [hasResidualSecrets] is the export gate: redaction is pattern-based, so the
 * exporter re-checks the redacted text and refuses to share if anything still
 * looks like a credential.
 */

/**
 * Names that carry a credential, with the prefixes providers actually emit:
 * `authToken`, `access_token`, `refresh-token`, `client_secret`, `x-api-key`.
 * The prefix list is explicit on purpose — a generic `token` match would also
 * redact sampler fields such as `max_tokens` and `tokenCount`, which are
 * diagnostics, not secrets.
 */
private const val SECRET_KEY =
    "(?:(?:auth|access|refresh|id|api|client|x|bearer|session)[-_])?" +
        "(?:api[-_]?key|apikey|token|secret|password|authorization|credential)"

private val BEARER = Regex("(?i)(bearer\\s+)[A-Za-z0-9._\\-]{8,}")
private val SK_KEY = Regex("(?i)\\bsk-[A-Za-z0-9._\\-]{6,}")
private val API_PARAM = Regex("(?i)($SECRET_KEY\\s*[=:]\\s*)[^\\s,;&\\\"']+")
private val QUOTED_API_PARAM = Regex(
    "(?i)($SECRET_KEY\\s*[=:]\\s*\\\")[^\\\"]*(\\\")",
)

private val AUTH_HEADER = Regex("(?i)(authorization\\s*[=:]\\s*)[^\\n\\r]+")
private val JSON_SECRET = Regex(
    "(?i)(\\\"$SECRET_KEY\\\"\\s*:\\s*\\\")[^\\\"]*(\\\")",
)
private val PRIVATE_KEY_BLOCK = Regex(
    "-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z ]*PRIVATE KEY-----",
)
private val PRIVATE_KEY_MARKER = Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----")
private val AWS_ACCESS_KEY = Regex("\\bAKIA[0-9A-Z]{16}\\b")
private val GOOGLE_API_KEY = Regex("\\bAIza[0-9A-Za-z_\\-]{35}\\b")

/**
 * Markers that should never survive redaction. The negative lookaheads skip the
 * bullet mask itself, so a redacted `api_key=••••••••` is not flagged again.
 * Every key form the redactor understands is also checked here; a key that one
 * list knows and the other does not is an export that either leaks or blocks
 * itself.
 */
private val RESIDUAL_SECRETS = listOf(
    Regex("(?i)bearer\\s+(?!•{4})[A-Za-z0-9._\\-]{8,}"),
    Regex("\\bsk-(?!•)[A-Za-z0-9._\\-]{6,}"),
    Regex("(?i)($SECRET_KEY)\\s*[=:]\\s*(?!•)[^\\s,;&\\\"']+"),
    Regex("(?i)($SECRET_KEY)\\s*[=:]\\s*\\\"(?!•)[^\\\"]+\\\""),
    Regex("(?i)authorization\\s*[=:]\\s*(?!•)\\S[^\\n\\r]*"),
    Regex("(?i)\\\"$SECRET_KEY\\\"\\s*:\\s*\\\"(?!•)[^\\\"]+\\\""),
    PRIVATE_KEY_MARKER,
    AWS_ACCESS_KEY,
    GOOGLE_API_KEY,
)

/**
 * Replaces every recognised credential with bullets.
 *
 * The pattern list covers bearer headers, OpenAI-style `sk-` keys, cloud access
 * keys, private-key blocks, quoted JSON fields and `key=value` / `key: value`
 * pairs for the common credential names. A secret is never re-emitted.
 */
fun redactSecrets(text: String): String {
    var out = text
    out = PRIVATE_KEY_BLOCK.replace(out, "••••••••")
    out = JSON_SECRET.replace(out) { match -> match.groupValues[1] + "••••••••" + match.groupValues[2] }
    out = BEARER.replace(out) { match -> match.groupValues[1] + "••••••••" }
    out = SK_KEY.replace(out, "••••••••")
    out = AWS_ACCESS_KEY.replace(out, "••••••••")
    out = GOOGLE_API_KEY.replace(out, "••••••••")
    out = QUOTED_API_PARAM.replace(out) { match -> match.groupValues[1] + "••••••••" + match.groupValues[2] }
    out = API_PARAM.replace(out) { match -> match.groupValues[1] + "••••••••" }
    out = AUTH_HEADER.replace(out) { match -> match.groupValues[1] + "••••••••" }
    return out
}

/** True if [text] still contains something the redactor would have to hide. */
fun hasResidualSecrets(text: String): Boolean = RESIDUAL_SECRETS.any { it.containsMatchIn(text) }
