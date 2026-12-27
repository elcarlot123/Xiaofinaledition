# GEMINI.md — 肖 Api Pro Engineering Governance

## 1. Architecture & Identity
- **Product Name:** `肖 Api Pro` (Android Multi-AI single-APK conversational client).
- **Logical Package Root:** `com.multiai.*` (isolated layers: `core.common`, `core.designsystem`, `core.security`, `core.network`, `core.database`, `feature.voucher`, `feature.chat`, `feature.settings`, `app`).
- **Build Toolchain:** **JDK 21** (`temurin`), Kotlin + Jetpack Compose + Material 3, KSP (replacing KAPT), Room (`exportSchema = true`), OkHttp SSE, Moshi codegen, Coil.
- **No Monoliths:** Keep screens, DTOs, interceptors, migrations, and crypto helpers separated by domain responsibility.

## 2. Locked Security Invariants
1. **Zero Provider API Key in APK (Option 1):**
   - Gemini/OpenAI master keys live EXCLUSIVELY on the server (`cloudflare-worker` Wrangler secrets / server env).
   - Never add an `apiKey` parameter to `ChatApiService`, `RelaySseClient`, or UI settings.
   - In `.github/workflows/build.yml`, `GEMINI_API_KEY` is referenced ONLY via `${{ secrets.GEMINI_API_KEY }}` inside isolated CI/relay steps.
2. **Relay-First Chat Streaming (Option 2B):**
   - All chat requests stream via HTTPS `@Url` override targeting the authorized Cloudflare Workers relay (`/v1/chat/stream`).
   - Every call passes through `DeviceAuthInterceptor` (`X-Device-ID` = `SHA-256(ANDROID_ID)`, Bearer session, nonce, UTC timestamp) and `HardLockoutInterceptor`.
3. **Hard Lockout on HTTP 401/403:**
   - Immediately wipes `EncryptedSessionStore`, sets `chatEnabled = false`, and routes to `ActivationScreen`.
4. **Voucher 2-Layer Binding, UTC & Anti-Replay:**
   - Vouchers stored hashed with server `VOUCHER_PEPPER` in D1 SQL.
   - Bound 1:1 to `SHA-256(ANDROID_ID)` on first activation; never expose raw `ANDROID_ID` or full 64-hex hash in UI/logs.
   - Expiry anchored to server UTC; grace warning banner shown when remaining `< 24h` or clock skew `> 5m`.
   - Short-lived nonce + timestamp guard activation, UTC refresh, and device migration against replay.
5. **Hybrid 64-Byte Challenge + HMAC Admin Gate (Option 3B):**
   - Discreet peanut-sized trigger (`~12x7.dp` visual, `48.dp` accessible touch target, long-press or triple-tap) in drawer footer.
   - APK performs local 64-byte hex challenge (128 hex chars), expiry, and 64-hex HMAC digest format checks **strictly for UX state transitions**.
   - APK NEVER stores `ADMIN_HMAC_SECRET`.
   - Cloudflare Workers performs authoritative HMAC-SHA256 verification and permanently enforces the **50 successful admin logins cap** in D1 SQL.
   - Admin logout MUST display a **hard warning dialog** stating consumed quota is never refunded.
6. **Automatic Redaction Before Export/Logging:**
   - `SecretRedactor` masks Bearer headers, API keys (`AIza...`, `sk-...`, `ghp_...`), session tokens, voucher codes (`XIAO-...`), 64-byte challenges, raw `ANDROID_ID`, and full SHA-256 device hashes (retaining short 8-char fingerprint only).
7. **Manual Assets Only (No Admin Upload UI):**
   - Launcher icon (`ic_launcher`), home assets, and 1:1 theme backdrops use the `xiao_` prefix (`xiao_dark_obsidian.json`, `xiao_dark_slate.json`, `xiao_dark_ember.json`).
   - `SoftSquareBackdrop` clamps texture `alpha` into `[0.03f, 0.12f]` with AA contrast scrim (`>= 4.5:1`).
   - Missing assets fall back cleanly to `xiao_dark_obsidian.json` / pure scrim.

## 3. Room Schema & Explicit Migration Rules
- `exportSchema = true` is mandatory (`room.schemaLocation` configured via KSP).
- `DatabaseMigrations.MIGRATION_1_2` MUST match column definitions verbatim in `ThreadEntity.kt` (`parent_thread_id`, `forked_from_message_id`) and `MessageEntity.kt` (`is_pinned`, `fallback_model_badge`).
- `fallbackToDestructiveMigration()` is strictly **FORBIDDEN** in release paths.

## 4. Streaming & UI Performance Rules
- Throttle SSE UI flushes (`STREAM_THROTTLE_MS = 60L`) so rapid token ticks do not cause recomposition flicker.
- Avoid full Markdown AST re-parse per tick; split fenced code blocks lazily and provide per-block auto-redacted Copy.
- Support `Job.cancel()`, retry, compact quota-saver mode (`max_tokens = 512`), and Quick Model Fallback Badges.

## 5. CI/CD Single-APK Guard
- `.github/workflows/build.yml` runs on `push`, `pull_request`, and `workflow_dispatch` (`build_type`, `flavor`, `abi_split`).
- Must use **JDK 21** via `actions/setup-java@v5`.
- Normalize `abi_split`: empty/`none`/`universal` → 1 universal APK without split; `arm64-v8a` or `armeabi-v7a` → 1 ABI APK only; fail-fast on invalid inputs. No multi-artifact matrix.

## 6. Forbidden Patterns
- Hardcoded API keys, peppers, salts, or HMAC secrets in Kotlin, XML, or Gradle.
- `apiKey` parameter on client network interfaces.
- `usesCleartextTraffic="true"` or `allowBackup="true"`.
- `fallbackToDestructiveMigration()` in production Room builders.
- Raw `ANDROID_ID` or full `X-Device-ID` hashes in UI, analytics, or exported Markdown.
- `matrix` multi-APK fan-out in `build.yml`.
