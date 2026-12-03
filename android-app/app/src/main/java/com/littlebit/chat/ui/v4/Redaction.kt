package com.littlebit.chat.ui.v4

/**
 * Credential redaction for diagnostics display and export.
 *
 * Pure Kotlin with no Android or Compose dependency, so the contract can be
 * unit-tested on a plain JVM. It runs on the whole text rather than per line:
 * a key split across a log line boundary is still a leak if it reaches a
 * screenshot, a shared file or a pasted crash report.
 *
 * [hasResidualSecrets] is the display and export gate: redaction is pattern-based, so the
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
    "(?:(?:auth|access|refresh|id|api|client|x|bearer|session)[-_]?)?" +
        "(?:api[-_]?key|token|secret|password|authorization|credential)"

private const val MASK = "••••••••"
private const val KEY_QUALIFIER = """(?:[A-Za-z0-9]+[-_.])*"""
private const val QUALIFIED_KEY = "$KEY_QUALIFIER$SECRET_KEY"
private const val CREDENTIAL_FIELD = """(?<![\w.-])(?:"$QUALIFIED_KEY"|'$QUALIFIED_KEY'|$QUALIFIED_KEY)\s*[=:]\s*+"""

private val QUOTED_VALUE = Regex(
    """($CREDENTIAL_FIELD)(["'])((?:\\[\s\S]|(?!\2)[^\\])*+)(\2|\\?\z)""",
    RegexOption.IGNORE_CASE,
)
private val AUTH_HEADER = Regex(
    """(?i)((?<![\w.-])${KEY_QUALIFIER}authorization\s*[=:][ \t]*+)([^"'\s][^\r\n]*)""",
)
private val UNQUOTED_VALUE = Regex("""(?i)($CREDENTIAL_FIELD)([^\s,;&"']+)""")
private val BEARER = Regex("""(?i)(bearer\s+)[A-Za-z0-9._-]{8,}""")
private val SK_KEY = Regex("""(?i)\bsk-[A-Za-z0-9._-]{6,}""")
private val PRIVATE_KEY_BLOCK = Regex(
    "-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z ]*PRIVATE KEY-----",
)
private val PRIVATE_KEY_MARKER = Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----")
private val AWS_ACCESS_KEY = Regex("\\bAKIA[0-9A-Z]{16}\\b")
private val GOOGLE_API_KEY = Regex("\\bAIza[0-9A-Za-z_\\-]{35}\\b")

/**
 * Replaces recognized credentials in diagnostic text with bullets.
 * Quoted values can contain escapes and span lines. An unfinished quoted value
 * is masked through the end of the trace.
 */
fun redactSecrets(text: String): String {
    var out = PRIVATE_KEY_BLOCK.replace(text, MASK)
    out = QUOTED_VALUE.replace(out) { match ->
        match.groupValues[1] + match.groupValues[2] + MASK + match.groupValues[2]
    }
    out = AUTH_HEADER.replace(out) { match -> match.groupValues[1] + MASK }
    out = UNQUOTED_VALUE.replace(out) { match -> match.groupValues[1] + MASK }
    out = BEARER.replace(out) { match -> match.groupValues[1] + MASK }
    out = SK_KEY.replace(out, MASK)
    out = AWS_ACCESS_KEY.replace(out, MASK)
    return GOOGLE_API_KEY.replace(out, MASK)
}

/** True if [text] still contains a recognizable credential. */
fun hasResidualSecrets(text: String): Boolean =
    QUOTED_VALUE.findAll(text).any { it.groupValues[3].isNotEmpty() && it.groupValues[3] != MASK } ||
        AUTH_HEADER.findAll(text).any { it.groupValues[2] != MASK } ||
        UNQUOTED_VALUE.findAll(text).any { it.groupValues[2] != MASK } ||
        BEARER.containsMatchIn(text) ||
        SK_KEY.containsMatchIn(text) ||
        PRIVATE_KEY_MARKER.containsMatchIn(text) ||
        AWS_ACCESS_KEY.containsMatchIn(text) ||
        GOOGLE_API_KEY.containsMatchIn(text)
