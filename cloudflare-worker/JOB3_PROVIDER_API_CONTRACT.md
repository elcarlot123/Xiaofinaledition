# JOB 3 — Tenant AI Provider and Dynamic Model Discovery Contract

Status of this increment: **backend provider discovery implemented on the JOB 3 feature branch; not yet deployed to staging and not yet integrated into Android**.

## Security and ownership rules

- A provider belongs to exactly one tenant. Every provider query includes both `tenant_id` and `provider_id`.
- Provider credentials are encrypted using the existing tenant/provider-bound AES-256-GCM envelope derived from `PROVIDER_ENCRYPTION_ROOT`. The key must be a server-side Worker secret and must be distinct from the Admin credential encryption key.
- Provider list, save, edit, test, discovery, and model catalog responses never return the stored API token.
- An Admin can edit provider name, Base URL, and metadata without resending the token. Omitting or sending an empty `api_token` preserves the existing encrypted token. Sending a non-empty `api_token` replaces it.
- Provider Base URLs may use any public hostname. No static ZephRouter-only host allowlist is required.
- Base URLs must use HTTPS/443, have no userinfo, and use a syntactically valid public DNS hostname. Literal IP addresses and reserved local/internal suffixes are rejected. All upstream provider requests use `redirect: "manual"`; redirects are rejected and never followed. Cloudflare Worker egress filtering must continue to reject DNS answers resolving to private, loopback, or link-local addresses. The real staging DNS-rebinding test remains mandatory.
- Provider URL validation does not establish that a provider is trustworthy. The Admin is responsible for choosing the provider and supplying its credential; the Worker enforces outbound network boundaries.

## Admin provider API

All routes require `X-Admin-Proof` for a live, non-revoked Seller Admin session scoped to the path tenant. Mutating and outbound-test routes require a role accepted by `canWrite` (owner/admin/operator).

| Method | Path | Purpose |
|---|---|---|
| GET | `/v2/admin/tenants/{tenantId}/providers` | List tenant providers; token is never included |
| POST | `/v2/admin/tenants/{tenantId}/providers` | Create provider with name, Base URL, API token and optional metadata |
| PUT | `/v2/admin/tenants/{tenantId}/providers/{providerId}` | Edit name, Base URL and metadata; optional non-empty token replaces saved token |
| DELETE | `/v2/admin/tenants/{tenantId}/providers/{providerId}` | Delete an unused provider (owner/admin only) |
| POST | `/v2/admin/tenants/{tenantId}/providers/{providerId}/test` | Test authenticated GET `{BaseURL}/models` without following redirects |
| POST | `/v2/admin/tenants/{tenantId}/providers/{providerId}/discover-models` | Retrieve and normalize the upstream model catalog |

### Dynamic model discovery

Request body is empty. The Worker decrypts only the credential belonging to the requested tenant/provider, then sends an authenticated GET to `{BaseURL}/models`.

The endpoint accepts OpenAI-compatible `data: []` or `models: []` responses. It accepts model records with a printable `id` and optional `name` / `display_name`; duplicate IDs are discarded. Response parsing is capped at 1 MiB and at 100 discovered models.

Successful response:

```json
{
  "provider_id": "provider-id",
  "models": [
    {
      "upstream_model_id": "vendor/model-a",
      "display_name": "Model A"
    }
  ],
  "total_available": 1,
  "truncated": false
}
```

This endpoint does not automatically enable a model or make it visible to buyers. Admin reviews the discovered list and persists selected mappings with the existing `PUT /v2/admin/tenants/{tenantId}/models` endpoint. Only persisted, active tenant mappings can be selected by buyers.

Error behavior:

- `403 tenant_admin_required` — missing, revoked, expired, or wrong-tenant Admin session.
- `403 forbidden` — role cannot run provider discovery.
- `404 provider_not_found` — provider does not exist or is disabled.
- `503 provider_encryption_key_missing` — server-side encryption secret is not configured.
- `503 provider_credential_unavailable` — stored credential cannot be decrypted.
- `503 provider_url_rejected` — stored provider URL fails public HTTPS validation.
- `502 provider_redirect_blocked` — provider attempted a redirect; the redirect target is never requested.
- `502 provider_model_discovery_failed` — upstream request failed or returned a non-success status.
- `502 provider_model_catalog_invalid` — invalid JSON, unsupported catalog structure, or response exceeded the size cap.
- `502 provider_model_catalog_empty` — no valid model IDs were returned.

No upstream response body, authorization header, or stored token is forwarded to the Android client.

## Buyer model and chat API

- `GET /v2/client/config` — tenant identity and active tenant model catalog for the authenticated buyer, including the selected `default_model` and optional `fallback_model`.
- `GET /v2/models` — active model IDs, default and fallback IDs from the buyer's authenticated tenant, not from a caller-supplied tenant ID.
- `PUT /v2/admin/tenants/{tenantId}/models` — persists reviewed mappings with at most one active default and at most one distinct, active fallback model. The fallback is optional; no fallback is invented when Admin leaves it unconfigured.
- `POST /v2/chat/completions` — authenticated tenant chat. An omitted model selects only that tenant's configured active default model. If the requested upstream model returns HTTP 429/5xx or the connection fails, the Worker may retry once using only that tenant's configured active fallback mapping. It never uses a global fallback or another tenant's provider. Response headers identify `X-Xiao-Active-Model` and, when failover occurred, `X-Xiao-Fallback-From`.

Migration `0008_tenant_model_fallback.sql` adds the explicit fallback field, tenant-local unique indexes for both the default and fallback selections, and database triggers that prevent the fallback from also being the default or being inactive. Existing model rows migrate with `is_fallback=0`, so no tenant gets an implicit fallback.

The Android client must use the authenticated tenant APIs and must not embed provider API tokens. JOB 5 integration is still pending. The v2 response streams the provider's OpenAI-compatible SSE body; Android must implement that response framing when adopting this route.

The legacy `/v1/chat/stream` route remains as a compatibility-only path. It no longer invents a ZephRouter URL or model ID, nor silently uses a global ZephRouter key when an explicitly imported legacy provider is absent. It must be retired only after Android has migrated to `/v2/chat/completions` and regression/E2E tests pass. Do not alter production resources as part of this branch.
