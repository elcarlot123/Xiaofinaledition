package com.multiai.core.common.security

/**
 * Automatic redaction filter enforced before copying, exporting (Markdown/JSON),
 * logging, or generating bug reports.
 *
 * Redacts:
 * - Bearer / Authorization headers and session tokens
 * - Provider API key shapes (AIza..., sk-..., ghp_..., generic key=value secrets)
 * - 64-byte admin challenge hex (128 hex chars) or base64 blobs
 * - Full X-Device-ID SHA-256 hashes (64 hex chars) -> keeps short 8-char fingerprint only
 * - Raw ANDROID_ID patterns (16-hex identifier labeled android_id/device_id)
 * - Admin gate secret hints / voucher raw codes
 */
object SecretRedactor {

    private val bearerRegex = Regex(
        pattern = "(?i)(authorization\\s*[:=]\\s*bearer\\s+|bearer\\s+)[A-Za-z0-9\\-._~+/]+=*",
    )
    private val providerKeyRegex = Regex(
        pattern = "\\b(AIza[0-9A-Za-z\\-_]{20,}|sk-[A-Za-z0-9\\-_]{16,}|ghp_[A-Za-z0-9]{20,}|xox[baprs]-[A-Za-z0-9\\-]{10,})\\b",
    )
    private val keyAssignmentRegex = Regex(
        pattern = "(?i)(api[_-]?key|session[_-]?token|voucher[_-]?code|admin[_-]?hmac|admin[_-]?proof[_-]?token|x-admin-proof|hmac[_-]?secret|x-device-id|android[_-]?id|pepper|salt)(\\s*[\"']?\\s*[:=]\\s*[\"']?)([^\\s\"',;}]{4,})",
    )
    private val challenge64ByteHexRegex = Regex(
        pattern = "\\b[0-9a-fA-F]{128}\\b",
    )
    private val challenge64ByteBase64Regex = Regex(
        pattern = "(?<![A-Za-z0-9+/])[A-Za-z0-9+/]{86}==(?![A-Za-z0-9+/=])",
    )
    private val sha256DeviceIdRegex = Regex(
        pattern = "\\b[0-9a-fA-F]{64}\\b",
    )
    private val voucherCodeRegex = Regex(
        pattern = "\\bXIAO-[A-Z0-9]{4}-[A-Z0-9]{4}(?:-[A-Z0-9]{4})?\\b",
    )

    fun redact(
        input: String,
        knownRawAndroidId: String? = null,
        knownDeviceIdHash: String? = null,
        knownSessionToken: String? = null,
    ): String {
        if (input.isEmpty()) return input
        var out = input

        // Exact dynamic secrets first
        if (!knownSessionToken.isNullOrBlank() && knownSessionToken.length >= 6) {
            out = out.replace(knownSessionToken, "[REDACTED_SESSION]")
        }
        if (!knownRawAndroidId.isNullOrBlank() && knownRawAndroidId.length >= 6) {
            out = out.replace(knownRawAndroidId, "[REDACTED_ANDROID_ID]")
        }
        if (!knownDeviceIdHash.isNullOrBlank() && knownDeviceIdHash.length >= 12) {
            val shortFp = shortFingerprint(knownDeviceIdHash)
            out = out.replace(knownDeviceIdHash, shortFp)
        }

        // Pattern-based redaction
        out = bearerRegex.replace(out) { match ->
            "${match.groupValues[1]}[REDACTED_BEARER]"
        }
        out = providerKeyRegex.replace(out, "[REDACTED_API_KEY]")
        out = keyAssignmentRegex.replace(out) { match ->
            "${match.groupValues[1]}${match.groupValues[2]}[REDACTED]"
        }
        out = voucherCodeRegex.replace(out, "[REDACTED_VOUCHER]")
        out = challenge64ByteHexRegex.replace(out, "[REDACTED_CHALLENGE_64B]")
        out = challenge64ByteBase64Regex.replace(out, "[REDACTED_CHALLENGE_64B]")
        out = sha256DeviceIdRegex.replace(out) { match ->
            shortFingerprint(match.value)
        }
        return out
    }

    fun shortFingerprint(fullHash: String): String {
        val clean = fullHash.trim()
        return if (clean.length <= 10) {
            "••••"
        } else {
            "${clean.take(4)}…${clean.takeLast(4)}"
        }
    }

    fun sanitizeRelayUrlForDisplay(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return "Not configured"
        val withoutQuery = trimmed.substringBefore("?").substringBefore("#")
        return redact(withoutQuery)
    }

    fun isSafeRelayBaseUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        if (!trimmed.startsWith("https://", ignoreCase = true)) return false
        if (trimmed.contains("?") || trimmed.contains("#")) return false
        val lower = trimmed.lowercase()
        if (lower.contains("api_key=") || lower.contains("key=") || lower.contains("sk-")) return false
        if (lower.contains("localhost") || lower.contains("127.0.0.1") || lower.contains("169.254.")) return false
        return true
    }

    fun buildRedactedMarkdownExport(
        threadTitle: String,
        modelId: String,
        messages: List<Pair<String, String>>,
        knownRawAndroidId: String? = null,
        knownDeviceIdHash: String? = null,
        knownSessionToken: String? = null,
    ): String = buildString {
        appendLine("# ${redact(threadTitle, knownRawAndroidId, knownDeviceIdHash, knownSessionToken)}")
        appendLine()
        appendLine("- Exported from: 肖 Api Pro (auto-redacted)")
        appendLine("- Model: `$modelId`")
        appendLine()
        messages.forEach { (role, body) ->
            appendLine("## ${role.uppercase()}")
            appendLine(redact(body, knownRawAndroidId, knownDeviceIdHash, knownSessionToken))
            appendLine()
        }
    }
}
