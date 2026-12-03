package com.littlebit.chat.ui.v4

/**
 * Credential redaction for diagnostics display and export.
 *
 * Pure Kotlin with no Android or Compose dependency, so the contract can be
 * unit-tested on a plain JVM. It runs on the whole text rather than per line:
 * a key split across a log line boundary is still a leak if it reaches a
 * screenshot, a shared file or a pasted crash report.
 */
private val BEARER = Regex("(?i)(bearer\\s+)[A-Za-z0-9._\\-]{8,}")
private val SK_KEY = Regex("(?i)\\bsk-[A-Za-z0-9._\\-]{6,}")
private val API_PARAM = Regex("(?i)((api[-_]?key|apikey|token|secret|password)\\s*[=:]\\s*)[^\\s,;&\\\"']+")
private val AUTH_HEADER = Regex("(?i)(authorization\\s*[=:]\\s*)[^\\n\\r]+")

/**
 * Replaces every recognised credential with bullets.
 *
 * The pattern list covers bearer headers, OpenAI-style `sk-` keys, and
 * `key=value` / `key: value` pairs for the common credential names. A secret is
 * never re-emitted in the result.
 */
fun redactSecrets(text: String): String {
    var out = text
    out = BEARER.replace(out) { match -> match.groupValues[1] + "••••••••" }
    out = SK_KEY.replace(out, "••••••••")
    out = API_PARAM.replace(out) { match -> match.groupValues[1] + "••••••••" }
    out = AUTH_HEADER.replace(out) { match -> match.groupValues[1] + "••••••••" }
    return out
}
