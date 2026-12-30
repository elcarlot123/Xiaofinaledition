# JOB 5 — Android Tenant Integration Checkpoint

Status: **Implementation in progress; draft PR CI and backend contract verification required.**

## Identity and session storage

- Buyer activation uses `POST /v2/vouchers/activate` and includes username, voucher code, and a per-request nonce. Device identity is supplied by the existing Android `DeviceAuthInterceptor` (X-Device-ID); the server creates a tenant-scoped buyer session.
- Voucher migration uses `POST /v2/vouchers/migrate`, the migration code, username, and nonce. The new server-issued session is stored with the returned tenant ID.
- The tenant ID and buyer session token are stored through the existing Android Keystore-backed encrypted session store; no provider key is stored in Android.
- Tenant Admin challenge/verify/session/logout calls use the v2 tenant Admin endpoints and `X-Admin-Proof`. The tenant ID is persisted encrypted with the Admin proof, allowing server validation/revocation after app restart.
- Admin HMAC is not generated from a value embedded in the APK. The Settings screen displays the canonical message `challenge_hex:nonce` for the separately provisioned Xiao Generate HMAC workflow.

## Provider settings

- Admin can enter Provider Name, Provider Base URL, and API Token manually.
- Create/edit/delete, connection test, model discovery and model mapping call the v2 tenant Admin API.
- Updating provider metadata or Base URL with an empty token preserves the stored server-side encrypted token; a non-empty token explicitly replaces it.
- Model catalog choices are loaded from the authenticated tenant. The selector no longer has a hardcoded ZephRouter model list or default.
- Admin can select one active tenant default and optional distinct active fallback model.
- When provider/model configuration is absent, the client displays that the tenant has not configured a provider; there is no silent default provider.

## Chat streaming

- Tenant buyers are routed to `POST /v2/chat/completions` using the buyer token and device identity from the existing interceptor.
- The client parses OpenAI-compatible Server-Sent Events, including `choices[0].delta.content`, `[DONE]`, and the active/fallback model response headers.
- A tenant buyer with no active model receives a configuration message, not a request to a baked-in provider.

## Still open

- The Worker currently has verified v2 buyer activation/migration, buyer config and tenant chat endpoints. It does not yet expose a dedicated voucher session refresh/renewal route. Android therefore validates an active tenant session by requesting `/v2/client/config`; it does not pretend this extends the server session. A tenant refresh/renewal route remains a backend contract gap.
- Buyer voucher history/migration recovery and Admin voucher creation still need full tenant API integration and HTTP E2E.
- The provider UI requires an actual Admin-provisioned tenant credential and provider key for a real connection/discovery test; no placeholder credential is used.
- Existing attachment selection and PDF/DOCX extraction are not yet fully represented in sent-message history. Voice-to-text remains to be implemented.
- Device/runtime Android tests, release build, APK secret scan and complete JOB 6 QA remain mandatory.
- This branch is not deployed to staging or production by this checkpoint. Production is strictly out of scope.


## 2026-12-30 — Reconciliation status after PR #43

- Current `main` baseline: `0c1f03ee47af8ef05c886839e310f8454582c5cc`.
- JOB 6 reconciliation is being performed separately on `reconcile/pr30-job6-security-qa`; PR #30 remains open and HOLD.
- Android tenant integration remains **partial**. Existing v2 tenant Admin voucher operations, package sync, buyer refresh, provider setup, and SSE chat integration must not be treated as full runtime acceptance solely from CI.
- Still open: migrate buyer package catalog to `/v2/client/packages`; tenant-scope local package catalog and encrypted Admin voucher history/Room DAO; verify provider connection/discovery using an authorized real test credential; complete attachment persistence, PDF/DOCX extraction, and voice-to-text; run Android runtime and current staging HTTP E2E only after separately authorized staging setup.
- CI-only reconciliation does not verify live staging Worker/D1, production D1 schema, or real provider credentials.
- No staging workflow, Worker deploy, remote D1 mutation, production deployment, secret update, rollback, or production migration was run. Migration `0009_voucher_renewal_receipts.sql` was not applied to production and remains unauthorized.
- Status: **PARTIALLY INTEGRATED / NOT RELEASE READY / PR #30 HOLD**.
