package com.multiai.app

import android.content.Context
import com.multiai.core.database.MultiAiDatabase
import com.multiai.core.network.api.ChatApiService
import com.multiai.core.network.api.VoucherApiService
import com.multiai.core.network.client.RelaySseClient
import com.multiai.core.network.interceptor.DeviceAuthInterceptor
import com.multiai.core.network.interceptor.HardLockoutInterceptor
import com.multiai.core.security.auth.AdminGateVerifier
import com.multiai.core.security.device.DeviceIdProvider
import com.multiai.core.security.storage.EncryptedSessionStore
import com.squareup.moshi.Moshi
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.util.concurrent.TimeUnit

/**
 * Manual dependency container for the single-APK container runtime.
 * Multi-module builds mirror these bindings via HiltConventionPlugin.
 */
class AppContainer(context: Context) {

    val sessionStore = EncryptedSessionStore(context)
    val deviceIdProvider = DeviceIdProvider(context)
    val adminGateVerifier = AdminGateVerifier(sessionStore)
    val hardLockoutInterceptor = HardLockoutInterceptor(sessionStore)

    private val moshi: Moshi = Moshi.Builder().build()

    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .addInterceptor(DeviceAuthInterceptor(deviceIdProvider, sessionStore))
        .addInterceptor(hardLockoutInterceptor)
        .build()

    // Placeholder base URL only — every service method overrides with @Url from validated HTTPS relay setting.
    private val retrofit: Retrofit = Retrofit.Builder()
        .baseUrl("https://relay.invalid/")
        .client(okHttpClient)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()

    val voucherApiService: VoucherApiService = retrofit.create(VoucherApiService::class.java)
    val chatApiService: ChatApiService = retrofit.create(ChatApiService::class.java)
    val relaySseClient = RelaySseClient(chatApiService, moshi)

    val database: MultiAiDatabase = MultiAiDatabase.create(context)
    val voucherPackageRepository = com.multiai.feature.voucher.domain.repository.VoucherPackageRepository(
        dao = database.voucherPackageDao(),
        apiService = voucherApiService,
    )
}
