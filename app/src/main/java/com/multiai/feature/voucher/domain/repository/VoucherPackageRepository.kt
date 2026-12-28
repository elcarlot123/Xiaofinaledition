package com.multiai.feature.voucher.domain.repository

import com.multiai.core.common.result.AppResult
import com.multiai.core.common.security.SecretRedactor
import com.multiai.core.database.dao.VoucherPackageDao
import com.multiai.core.database.entity.VoucherPackageEntity
import com.multiai.core.network.api.VoucherApiService
import com.multiai.core.network.model.SaveVoucherPackagesRequest
import com.multiai.core.network.model.VoucherPackageDto
import kotlinx.coroutines.flow.Flow
import java.text.NumberFormat
import java.util.Locale
import java.util.UUID

/**
 * Coordinates local Room caching and optional Cloudflare Workers sync for voucher packages.
 * Never persists raw voucher codes, salts/peppers, HMAC secrets, or provider API keys.
 */
class VoucherPackageRepository(
    private val dao: VoucherPackageDao,
    private val apiService: VoucherApiService,
) {
    val activePackages: Flow<List<VoucherPackageEntity>> = dao.observeActivePackages()
    val allPackages: Flow<List<VoucherPackageEntity>> = dao.observeAllPackages()

    suspend fun upsertLocal(
        editingId: String?,
        name: String,
        durationDays: Int,
        priceIdr: Long,
        currency: String,
        quotaNote: String,
        isActive: Boolean,
        sortOrder: Int,
    ): AppResult<VoucherPackageEntity> {
        val cleanName = name.trim()
        val cleanNote = quotaNote.trim()
        val cleanCurrency = currency.trim().uppercase(Locale.ROOT).ifEmpty { "IDR" }

        if (cleanName.isEmpty() || cleanName.length > 80) {
            return AppResult.Error("Nama paket wajib diisi (1–80 karakter).")
        }
        if (priceIdr <= 0L) {
            return AppResult.Error("Harga paket harus lebih dari 0.")
        }
        if (durationDays !in 1..3650) {
            return AppResult.Error("Durasi harus di antara 1 sampai 3650 hari.")
        }
        if (cleanCurrency !in setOf("IDR", "USD")) {
            return AppResult.Error("Mata uang didukung: IDR atau USD.")
        }
        if (containsForbiddenSecretShape(cleanName) || containsForbiddenSecretShape(cleanNote)) {
            return AppResult.Error("Dilarang memasukkan kode voucher mentah atau API key di katalog paket.")
        }

        val entity = VoucherPackageEntity(
            id = editingId?.takeIf { it.isNotBlank() } ?: "pkg_${UUID.randomUUID().toString().take(12)}",
            name = cleanName,
            durationDays = durationDays,
            priceIdr = priceIdr,
            currency = cleanCurrency,
            quotaNote = cleanNote.take(240),
            isActive = isActive,
            sortOrder = sortOrder,
            updatedAtUtcMs = System.currentTimeMillis(),
        )
        dao.upsertPackage(entity)
        return AppResult.Success(entity)
    }

    suspend fun toggleActive(packageId: String, active: Boolean) {
        dao.setPackageActive(packageId, active, System.currentTimeMillis())
    }

    suspend fun deletePackage(packageId: String) {
        dao.deletePackage(packageId)
    }

    suspend fun refreshCatalogFromRelay(relayBaseUrl: String): AppResult<Int> {
        val cleanBase = relayBaseUrl.trim().trimEnd('/')
        if (!SecretRedactor.isSafeRelayBaseUrl(cleanBase)) {
            return AppResult.Error(
                "Offline / Relay HTTPS belum terhubung. Daftar menampilkan paket lokal yang disimpan admin.",
            )
        }
        return try {
            val res = apiService.getVoucherPackages("$cleanBase/v1/voucher/packages")
            val activeEntities = res.packages.filter { it.isActive }.map { it.toEntity() }
            dao.replaceActivePackages(activeEntities)
            AppResult.Success(activeEntities.size)
        } catch (http: retrofit2.HttpException) {
            AppResult.Error(
                "Gagal memuat katalog dari server (HTTP ${http.code()}). Data lokal tetap dipertahankan.",
                httpCode = http.code(),
            )
        } catch (io: java.io.IOException) {
            AppResult.Error(
                "Tidak dapat menghubungi server relay (offline/timeout). Periksa koneksi internet Anda.",
                cause = io,
            )
        } catch (t: Throwable) {
            AppResult.Error(
                SecretRedactor.redact(t.message ?: "Gagal menyinkronkan katalog."),
                cause = t,
            )
        }
    }

    suspend fun syncAllPackagesToRelay(
        relayBaseUrl: String,
        adminProofToken: String?,
    ): AppResult<Int> {
        val cleanBase = relayBaseUrl.trim().trimEnd('/')
        if (!SecretRedactor.isSafeRelayBaseUrl(cleanBase)) {
            return AppResult.Error("Perubahan tersimpan lokal. Hubungkan Relay HTTPS untuk sinkronisasi server.")
        }
        if (adminProofToken.isNullOrBlank()) {
            return AppResult.Error("Token admin server belum aktif. Buka ulang gerbang HMAC setelah relay terhubung.", httpCode = 401)
        }
        return try {
            val localList = dao.getAllPackagesSnapshot()
            val res = apiService.saveAdminVoucherPackages(
                endpointUrl = "$cleanBase/v1/admin/voucher-packages",
                adminProofToken = adminProofToken,
                request = SaveVoucherPackagesRequest(packages = localList.map { it.toDto() }),
            )
            dao.replaceAllPackages(res.packages.map { it.toEntity() })
            AppResult.Success(res.saved)
        } catch (http: retrofit2.HttpException) {
            AppResult.Error("Sinkronisasi ditolak server (HTTP ${http.code()}).", httpCode = http.code())
        } catch (t: Throwable) {
            AppResult.Error(SecretRedactor.redact(t.message ?: "Sinkronisasi katalog gagal."), cause = t)
        }
    }

    private fun containsForbiddenSecretShape(value: String): Boolean {
        return FORBIDDEN_SECRET_REGEX.containsMatchIn(value)
    }

    companion object {
        private val FORBIDDEN_SECRET_REGEX = Regex(
            "(?i)(AIza[0-9A-Za-z\\-_]{20,}|sk-[A-Za-z0-9\\-_]{16,}|ghp_[A-Za-z0-9]{20,}|XIAO-[A-Z0-9]{4}-[A-Z0-9]{4}(?:-[A-Z0-9]{4})?)",
        )

        fun formatPrice(price: Long, currency: String): String {
            return when (currency.uppercase(Locale.ROOT)) {
                "USD" -> "$${NumberFormat.getNumberInstance(Locale.US).format(price)}"
                else -> "Rp ${NumberFormat.getNumberInstance(Locale("id", "ID")).format(price)}"
            }
        }
    }
}

private fun VoucherPackageDto.toEntity(): VoucherPackageEntity = VoucherPackageEntity(
    id = id,
    name = name,
    durationDays = durationDays,
    priceIdr = priceIdr,
    currency = currency,
    quotaNote = quotaNote,
    isActive = isActive,
    sortOrder = sortOrder,
    updatedAtUtcMs = updatedAtUtcMs,
)

private fun VoucherPackageEntity.toDto(): VoucherPackageDto = VoucherPackageDto(
    id = id,
    name = name,
    durationDays = durationDays,
    priceIdr = priceIdr,
    currency = currency,
    quotaNote = quotaNote,
    isActive = isActive,
    sortOrder = sortOrder,
    updatedAtUtcMs = updatedAtUtcMs,
)
