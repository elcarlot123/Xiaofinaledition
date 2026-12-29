# JOB 5 — Android Tenant Integration Checkpoint

Status: **Partially integrated; PR #32 adds Android tenant Admin voucher create/list/package sync and buyer refresh. Runtime acceptance and local Room/catalog tenant isolation remain open.**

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

- PR #32 integrates `POST /v2/vouchers/refresh`; it validates the current buyer session/device binding and returns server time plus the unchanged voucher expiry. It does not extend voucher TTL. This path still needs current staging HTTP E2E.
- PR #32 moves tenant Admin voucher list/create and Admin package sync to tenant-scoped v2 endpoints. The buyer package catalog still uses legacy `/v1/voucher/packages`; migrate it to `/v2/client/packages` and scope the local package table/DAO by tenant.
- The provider UI requires an actual Admin-provisioned tenant credential and provider key for a real connection/discovery test; no placeholder credential is used.
- Local Admin voucher history is encrypted at rest, but the current main Room entity/DAO still does not include or filter by `tenant_id`. PR #33 proposes the schema v5 migration and DAO isolation; reconcile it with PR #32 and rerun Room migration tests before merge.
- Existing attachment selection and PDF/DOCX extraction are not yet fully represented in sent-message history. Voice-to-text remains to be implemented.
- Device/runtime Android tests, release build, APK secret scan and complete JOB 6 QA remain mandatory.
- This branch is not deployed to staging or production by this checkpoint. Production is strictly out of scope.
