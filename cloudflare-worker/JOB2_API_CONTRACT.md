# Xiao Ai JOB 2 — Multi-Tenant API Contract

This document is the integration contract for JOB 3 (Android client/admin integration), JOB 4 (voucher and package workflows), and JOB 5 (QA/security validation).

## Contract invariants

- Tenant identifiers are opaque strings. Xiao Official is `seller_001` (slug `xiao-official`); do not infer a tenant from a username or client-supplied header.
- Seller Admin authorization is a 30-day server session, scoped by `tenant_id`. It is not bound to a Device ID.
- Every Seller Admin request sends `X-Admin-Proof: <admin_proof_token>`; the requested tenant is part of the URL or `tenant_id` query and is independently checked against the session membership.
- Buyer voucher activation is one-time. The first successful activation binds the voucher to the supplied 64-hex `X-Device-ID`; a second activation must fail.
- Voucher expiry is calculated from creation time, not first activation.
- Provider API tokens are write-only from the API: they are never included in provider list/detail responses.
- Never send API secrets in query strings, logs, analytics, or Android APK configuration.

## Authentication

### Seller Admin credential provisioning

Platform administrator (existing platform admin session in `X-Admin-Proof`):

`POST /v2/platform/tenants/{tenant_id}/admins`

Request:
```json
{ "username": "seller-admin", "role": "owner" }
```

Roles: `owner`, `admin`, `operator`, `viewer`.

Response (credential shown once):
```json
{
  "admin_id": "opaque-id",
  "username": "seller-admin",
  "tenant_id": "seller-id",
  "role": "owner",
  "admin_hmac_secret": "one-time-secret",
  "warning": "Credential is shown once. Store it securely; it is not returned again."
}
```

The `admin_hmac_secret` is the Seller Admin HMAC credential. Keep it in secure client storage; do not treat it as a session token.

### Challenge / verify

1. `POST /v2/admin/auth/challenge`
   ```json
   { "tenant_id": "seller-id", "username": "seller-admin" }
   ```
   Returns `challenge_id`, `challenge_hex`, `nonce`, `expires_at_utc_ms`, and `server_utc_ms`. Challenge lifetime: five minutes.

2. Compute HMAC-SHA256 using the Seller Admin credential over the UTF-8 message `{challenge_hex}:{nonce}`, encoded as lowercase hexadecimal.

3. `POST /v2/admin/auth/verify`
   ```json
   {
     "challenge_id": "challenge-id",
     "challenge_hex": "hex-challenge",
     "nonce": "hex-nonce",
     "hmac_tag_hex": "lowercase-hmac-sha256"
   }
   ```
   Returns `admin_proof_token`, `tenant_id`, and `expires_at_utc_ms`. The challenge is single-use.

4. Use the returned token in `X-Admin-Proof` for Seller Admin endpoints.

Session endpoints:
- `GET /v2/admin/session?tenant_id={tenant_id}` — returns `valid`, `tenant_id`, `admin_id`, and `role`.
- `POST /v2/admin/logout` — revokes the Seller Admin session associated with `X-Admin-Proof`.



The legacy import endpoint is compatibility-only: Android must not call it, no tenant requires it, and it must never establish an implicit/default provider. New provider configurations are entered explicitly by each tenant Admin through the provider CRUD endpoints.

## Seller Admin API

All paths below are tenant-scoped. Except for the platform endpoints and authentication challenge/verify, send `X-Admin-Proof`.

| Method | Path | Purpose | Authorization |
|---|---|---|---|
| GET | `/v2/platform/tenants` | List tenants | Platform admin |
| POST | `/v2/platform/tenants` | Create tenant | Platform admin |
| POST | `/v2/platform/tenants/{tenant_id}/admins` | Provision Seller Admin | Platform admin |
| POST | `/v2/platform/legacy-provider/import` | Deprecated one-time legacy migration only; not part of normal tenant provisioning | Platform admin (legacy only) |
| GET | `/v2/admin/tenants/{tenant_id}/providers` | List provider configs (no token) | Tenant admin |
| POST | `/v2/admin/tenants/{tenant_id}/providers` | Create provider config | owner/admin/operator |
| PUT | `/v2/admin/tenants/{tenant_id}/providers/{provider_id}` | Replace provider config and token | owner/admin/operator |
| DELETE | `/v2/admin/tenants/{tenant_id}/providers/{provider_id}` | Delete unused provider | owner/admin |
| POST | `/v2/admin/tenants/{tenant_id}/providers/{provider_id}/test` | Test provider `/models` endpoint | Tenant admin |
| GET | `/v2/admin/tenants/{tenant_id}/models` | List public model mappings | Tenant admin |
| PUT | `/v2/admin/tenants/{tenant_id}/models` | Replace model mappings (max 100) | owner/admin/operator |
| GET | `/v2/admin/tenants/{tenant_id}/packages` | List packages | Tenant admin |
| PUT | `/v2/admin/tenants/{tenant_id}/packages` | Replace/sync packages (max 50) | owner/admin/operator |
| GET | `/v2/client/packages` | Read active packages for authenticated buyer tenant | `Authorization: Bearer <session_token>`, `X-Device-ID`
| GET | `/v2/admin/tenants/{tenant_id}/buyers` | List tenant buyers and voucher counts | Tenant admin |
| GET | `/v2/admin/tenants/{tenant_id}/vouchers` | List tenant vouchers | Tenant admin |
| POST | `/v2/admin/tenants/{tenant_id}/vouchers` | Generate voucher | owner/admin/operator |
| POST | `/v2/admin/tenants/{tenant_id}/vouchers/{voucher_id}/migration-code` | Issue one-time 15-minute device migration code | owner/admin/operator |

Provider create/replace request:
```json
{
  "provider_name": "Provider name",
  "base_url": "https://approved-host.example/v1",
  "api_token": "provider-secret-token",
  "metadata": {}
}
```
Provider Base URL is entered manually by the tenant Admin and must use HTTPS with a public hostname. There is no platform-wide single-host allowlist and no ZephRouter hostname requirement. The Worker rejects IP-literal/private/local targets, URL credentials, unsupported ports, malformed hosts, and redirects; DNS-rebinding protection must also be verified against the deployed Cloudflare egress path. The API returns provider metadata and `token_stored`, never plaintext token.

Model mapping PUT request:
```json
{
  "models": [{
    "public_model_id": "seller-model",
    "provider_id": "provider-id",
    "upstream_model_id": "upstream-model",
    "display_name": "Display name",
    "is_default": true,
    "is_active": true,
    "sort_order": 0
  }]
}
```
At most one model may have `is_default=true`. Each provider reference must belong to the same tenant.

Package PUT request:
```json
{
  "packages": [{
    "id": "package-id",
    "name": "Package name",
    "duration_days": 30,
    "price_idr": 10000,
    "currency": "IDR",
    "quota_note": "",
    "is_active": true,
    "sort_order": 0
  }]
}
```
Allowed currencies are `IDR` and `USD`; the current storage field remains named `price_idr` for compatibility. Package IDs are unique within a tenant, not globally; different sellers may both use IDs such as `basic` and `premium`. Package synchronization deactivates omitted packages rather than deleting rows; packages referenced by vouchers or idempotency records cannot be deleted.

Admin package GET returns `packages` with SQLite `is_active` integer flags (`0` or `1`); Admin package PUT returns the number of saved rows in `saved`. `GET /v2/client/packages` returns only active packages for the tenant derived from the authenticated buyer session, with `is_active` as an integer and `server_utc_ms`; caller-supplied tenant identifiers are ignored. Android must use distinct read/write DTOs for these shapes.

Voucher generation:
- Header: `Idempotency-Key` (16–64 characters: letters, digits, dot, underscore, hyphen).
- Request: `{"username":"buyer-name","package_id":"package-id"}`.
- The response includes `voucher_code`, `voucher_id`, `package_id`, `created_at_utc_ms`, `expires_at_utc_ms`, and a 15-minute recovery expiry.
- Replaying the same key and same request is idempotent. Reusing it for a different request returns `409 idempotency_key_conflict`. After the recovery window the voucher code is not returned again.

## Buyer API

| Method | Path | Purpose | Required headers |
|---|---|---|---|
| POST | `/v2/vouchers/activate` | One-time voucher activation | `X-Device-ID` (64 hex) |
| POST | `/v2/vouchers/refresh` | Refresh/validate existing buyer session | `Authorization: Bearer <session_token>`, `X-Device-ID` |
| POST | `/v2/vouchers/migrate` | One-time voucher device migration | `X-Device-ID` (64 hex) |
| GET | `/v2/client/config` | Tenant config and enabled models | `Authorization: Bearer <session_token>`, `X-Device-ID` |
| GET | `/v2/models` | Enabled public model list | `Authorization: Bearer <session_token>`, `X-Device-ID` |
| POST | `/v2/chat/completions` | Tenant-routed streaming chat | `Authorization: Bearer <session_token>`, `X-Device-ID` |

Activation request:
```json
{
  "username": "buyer-name",
  "voucher_code": "XIAO-XXXXXXXX-XXXXXXXX",
  "nonce": "unique-random-nonce"
}
```
A successful response contains `session_token`, `tenant_id`, `username`, `expires_at_utc_ms`, and `server_utc_ms`. A voucher already bound or expired is rejected. Activation attempts are rate-limited to five attempts per username and ten per source IP in a rolling 15-minute window; a limited response uses HTTP `429`, `error: activation_rate_limited`, and `Retry-After`. This is an activation-abuse control, not a voucher-generation cooldown.

Device migration:
1. Seller Admin issues a code for an already-activated, eligible voucher using `POST /v2/admin/tenants/{tenant_id}/vouchers/{voucher_id}/migration-code`.
2. The code is shown once, expires after 15 minutes, and issuing a replacement invalidates previous unused codes for that voucher.
3. The new device calls `POST /v2/vouchers/migrate` with `{"username":"buyer-name","migration_code":"XIAO-MIG-...","nonce":"unique-random-nonce"}` and its new 64-hex `X-Device-ID`.
4. The code is consumed once, the voucher is rebound, previous buyer sessions are revoked, and a new session token is returned. Voucher expiry is not extended.

`POST /v2/vouchers/refresh` validates the current session/device binding and returns server time and the unchanged voucher expiry. Buyer tenant identity always comes from the authenticated session; a caller-supplied `tenant_id` is ignored.


Chat request uses an OpenAI-compatible JSON body:
```json
{
  "model": "seller-model",
  "messages": [{ "role": "user", "content": "Hello" }],
  "max_tokens": 2048
}
```
The response is a streaming `text/event-stream`. The public model ID is resolved only inside the authenticated buyer's tenant. Image content currently accepts data URLs for JPEG, PNG, or WebP; maximum four images and approximately 7 MiB per encoded image.

## D1 schema and relationship map

| Table | Tenant key | Purpose / key relationships |
|---|---|---|
| `tenants` | `tenant_id` PK | Seller account and lifecycle status |
| `admin_identities` | Global `admin_id` PK | Global identity/username |
| `tenant_admins` | `tenant_id, admin_id` PK | Tenant membership and role |
| `tenant_admin_credentials` | `tenant_id, admin_id` PK | AES-GCM encrypted per-tenant admin credential |
| `tenant_admin_challenges` | `tenant_id, admin_id` FK | Single-use challenge bound to membership |
| `tenant_providers` | `tenant_id, provider_id` PK | Encrypted provider token and provider URL |
| `tenant_models` | `tenant_id, public_model_id` PK | Model mapping; composite FK to same-tenant provider |
| `buyer_accounts` | `tenant_id, buyer_id` PK | Tenant-local buyer identity |
| `voucher_packages` | `tenant_id, id` composite PK | Tenant-local packages; package IDs may repeat across sellers |
| `vouchers` | `tenant_id` | Voucher ownership, buyer, package and one-device binding |
| `sessions` | `tenant_id` | Buyer session linked to same-tenant voucher |
| `voucher_idempotency` | `tenant_id` | Tenant-scoped voucher generation replay protection |
| `migration_codes` | `tenant_id` | Legacy voucher migration codes |
| `admin_sessions` | `tenant_id, admin_id` nullable for legacy platform admin | Platform or tenant admin session |
| `audit_logs` | `tenant_id` | Tenant audit events |

Core relationships:
- `tenants 1—N tenant_admins N—1 admin_identities`.
- `tenant_admins 1—1 tenant_admin_credentials`; challenges reference the same membership.
- `tenants 1—N tenant_providers 1—N tenant_models`; model-to-provider FK includes `tenant_id`.
- `tenants 1—N buyer_accounts 1—N vouchers`.
- `tenants 1—N voucher_packages 1—N vouchers`.
- `tenants 1—N vouchers 1—N sessions`.
- Voucher package, session, idempotency, buyer, provider, and model references must remain within one tenant.

## Error contract

Clients should branch on the stable `error` code, not the human-readable message. Common status codes:
- `400`: malformed/invalid payload or configuration.
- `401`: missing/invalid platform or buyer authentication.
- `403`: tenant membership/role denied, model not allowed, or invalid challenge signature.
- `404`: tenant, provider, or package not found.
- `409`: duplicate slug, idempotency conflict, already activated voucher, or cross-tenant reference rejected.
- `413`: attachment/payload exceeds limits.
- `429`: rate limited (where the legacy activation flow applies).
- `503`: required encryption key/configuration unavailable or provider configuration rejected.
- `502`: upstream provider unavailable/error.

## Integration and QA notes

- Never send `tenant_id` as proof of authorization; it is only a selector and the Worker verifies membership.
- Test every tenant route using two tenants and two different Seller Admin memberships; a token from tenant A must receive a denial for tenant B.
- Test database-level cross-tenant references for package, voucher/session, provider/model, and buyer/voucher.
- Test challenge replay, session expiry/revocation, provider token tampering, and public HTTPS URL validation, private/internal target rejection, redirects, and DNS rebinding.
- Do not run migrations against production or deploy the Worker as part of JOB 2 implementation.
- Worker CORS explicitly allows DELETE for browser-based provider management; native Android clients are not subject to browser CORS.
