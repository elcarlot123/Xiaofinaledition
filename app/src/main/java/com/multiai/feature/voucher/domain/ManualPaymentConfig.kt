package com.multiai.feature.voucher.domain

import com.multiai.core.common.security.SecretRedactor

data class ManualPaymentConfig(
    val methodLabel: String,
    val instructions: String,
    val qrisPayload: String,
) {
    companion object {
        fun validate(methodLabel: String, instructions: String, qrisPayload: String): ManualPaymentConfig? {
            val method = methodLabel.trim()
            val note = instructions.trim()
            val qris = qrisPayload.trim()
            if (method.isBlank() || note.isBlank() || qris.isBlank()) return null
            if (method.length > 60 || note.length > 1000 || qris.length > 2000) return null
            val combined = listOf(method, note, qris).joinToString("\n")
            if (combined.any { it.isISOControl() && it !in '\n'..'\r' }) return null
            val hasUnsafeScheme = URI_SCHEME.findAll(combined)
                .any { it.groupValues[1].lowercase() != "https" }
            if (hasUnsafeScheme) return null
            val safeMethod = SecretRedactor.redact(method)
            val safeNote = SecretRedactor.redact(note)
            val safeQris = SecretRedactor.redact(qris)
            if (safeMethod.isBlank() || safeNote.isBlank() || safeQris.isBlank()) return null
            return ManualPaymentConfig(safeMethod, safeNote, safeQris)
        }

        private val URI_SCHEME = Regex("(?i)\\b([a-z][a-z0-9+.-]*):")
    }
}
