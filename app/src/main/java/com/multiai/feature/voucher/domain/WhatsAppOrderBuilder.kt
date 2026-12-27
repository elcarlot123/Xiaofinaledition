package com.multiai.feature.voucher.domain

import com.multiai.core.common.security.SecretRedactor
import com.multiai.core.database.entity.VoucherPackageEntity
import com.multiai.feature.voucher.domain.repository.VoucherPackageRepository
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Pure domain helper for building safe, redacted WhatsApp voucher order messages and `wa.me` URIs.
 *
 * SECURITY INVARIANTS:
 * - Seller WhatsApp number accepts international digits ONLY (no '+', spaces, or punctuation).
 * - Order message contains ONLY commercial package metadata + short device fingerprint.
 * - Passes through [SecretRedactor.redact] to guarantee zero bearer tokens, voucher codes,
 *   64-byte admin challenges, X-Admin-Proof tokens, or raw ANDROID_ID values leak out.
 */
object WhatsAppOrderBuilder {

    private val SELLER_NUMBER_REGEX = Regex("^[1-9][0-9]{7,14}$")
    private val SHORT_FINGERPRINT_REGEX = Regex("^[0-9a-fA-F]{4}…[0-9a-fA-F]{4}$")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private const val MAX_STORE_LABEL_LENGTH = 60
    const val WA_ME_BASE_PREFIX = "https://wa.me/"

    sealed interface OrderLaunchPlan {
        data class Ready(
            val sellerNumber: String,
            val waUrl: String,
            val redactedMessage: String,
        ) : OrderLaunchPlan

        data class Fallback(
            val reason: String,
            val redactedMessage: String,
        ) : OrderLaunchPlan
    }

    fun isValidSellerNumber(raw: String): Boolean {
        return SELLER_NUMBER_REGEX.matches(raw.trim())
    }

    fun sanitizeStoreLabel(
        raw: String,
        knownRawAndroidId: String? = null,
        knownDeviceIdHash: String? = null,
        knownSessionToken: String? = null,
    ): String {
        val collapsed = raw.trim().replace(WHITESPACE_REGEX, " ").take(MAX_STORE_LABEL_LENGTH)
        return SecretRedactor.redact(
            input = collapsed,
            knownRawAndroidId = knownRawAndroidId,
            knownDeviceIdHash = knownDeviceIdHash,
            knownSessionToken = knownSessionToken,
        )
    }

    fun safeShortFingerprint(raw: String): String {
        val clean = raw.trim()
        return when {
            clean.isEmpty() -> "••••"
            SHORT_FINGERPRINT_REGEX.matches(clean) -> clean
            clean.length > 10 -> SecretRedactor.shortFingerprint(clean)
            else -> "••••"
        }
    }

    fun buildOrderMessage(
        pkg: VoucherPackageEntity,
        deviceFingerprint: String,
        sellerStoreLabel: String = "",
        knownRawAndroidId: String? = null,
        knownDeviceIdHash: String? = null,
        knownSessionToken: String? = null,
    ): String {
        val cleanStore = sanitizeStoreLabel(
            raw = sellerStoreLabel,
            knownRawAndroidId = knownRawAndroidId,
            knownDeviceIdHash = knownDeviceIdHash,
            knownSessionToken = knownSessionToken,
        )
        val greeting = if (cleanStore.isNotEmpty()) {
            "Halo $cleanStore, saya ingin memesan voucher 肖 Api Pro:"
        } else {
            "Halo Admin, saya ingin memesan voucher 肖 Api Pro:"
        }
        val formattedPrice = VoucherPackageRepository.formatPrice(pkg.priceIdr, pkg.currency)
        val shortFp = safeShortFingerprint(deviceFingerprint)

        val raw = buildString {
            appendLine(greeting)
            appendLine("- ID Paket: ${pkg.id}")
            appendLine("- Nama Paket: ${pkg.name}")
            appendLine("- Durasi: ${pkg.durationDays} hari")
            appendLine("- Harga: $formattedPrice")
            appendLine("- Fingerprint Perangkat: $shortFp")
            append("Mohon info pembayaran & kode voucher resminya. Terima kasih.")
        }

        return SecretRedactor.redact(
            input = raw,
            knownRawAndroidId = knownRawAndroidId,
            knownDeviceIdHash = knownDeviceIdHash,
            knownSessionToken = knownSessionToken,
        )
    }

    fun buildWhatsAppOrderUri(sellerNumber: String, message: String): String? {
        val cleanNumber = sellerNumber.trim()
        if (!isValidSellerNumber(cleanNumber)) return null
        val encoded = URLEncoder.encode(message, StandardCharsets.UTF_8.name())
            .replace("+", "%20")
        return "$WA_ME_BASE_PREFIX$cleanNumber?text=$encoded"
    }

    fun resolveOrderPlan(
        sellerNumber: String,
        pkg: VoucherPackageEntity,
        deviceFingerprint: String,
        sellerStoreLabel: String = "",
        knownRawAndroidId: String? = null,
        knownDeviceIdHash: String? = null,
        knownSessionToken: String? = null,
    ): OrderLaunchPlan {
        val message = buildOrderMessage(
            pkg = pkg,
            deviceFingerprint = deviceFingerprint,
            sellerStoreLabel = sellerStoreLabel,
            knownRawAndroidId = knownRawAndroidId,
            knownDeviceIdHash = knownDeviceIdHash,
            knownSessionToken = knownSessionToken,
        )
        val cleanNumber = sellerNumber.trim()
        if (cleanNumber.isEmpty()) {
            return OrderLaunchPlan.Fallback(
                reason = "Nomor WhatsApp penjual belum diatur oleh admin di Pengaturan. " +
                    "Salin pesan pesanan di bawah ini untuk dikirim secara manual.",
                redactedMessage = message,
            )
        }
        val waUrl = buildWhatsAppOrderUri(cleanNumber, message)
            ?: return OrderLaunchPlan.Fallback(
                reason = "Format nomor WhatsApp penjual belum valid. " +
                    "Salin pesan pesanan di bawah ini untuk dikirim secara manual.",
                redactedMessage = message,
            )
        return OrderLaunchPlan.Ready(
            sellerNumber = cleanNumber,
            waUrl = waUrl,
            redactedMessage = message,
        )
    }

    fun isSafeWhatsAppOrderUrl(url: String): Boolean {
        if (!url.startsWith(WA_ME_BASE_PREFIX, ignoreCase = false)) return false
        val afterBase = url.removePrefix(WA_ME_BASE_PREFIX)
        val numberPart = afterBase.substringBefore("?")
        return isValidSellerNumber(numberPart)
    }
}
