# Cloudflare Worker Security Audit

Audit scope: Worker source, tenant-scoped D1 access, provider/model routes, authentication/session handling, request parsing, and upstream provider calls. Android buyer BYOK and seller registration are explicitly out of scope.

## Findings and remediation

| Area | Finding | Severity | Remediation / status |
|---|---|---:|---|
| Legacy admin session isolation | Legacy `/v1/admin/session` and `/v1/admin/logout` accepted both platform sessions and `seller_001` tenant sessions. This blurred the platform/tenant privilege boundary. | High | Fixed on this branch: legacy routes now require `tenant_id IS NULL AND admin_id IS NULL`. |
| Nonce replay race | Legacy nonce consumption used SELECT followed by INSERT, allowing concurrent requests to race between the two operations. | Medium | Fixed on this branch: atomic `INSERT OR IGNORE` with affected-row check and bounded nonce format. |
| Tenant model catalog | Buyer catalog returned active model mappings even if their provider had been disabled. Chat routing separately rejected the inactive provider, causing stale/unusable catalog entries. | Medium | Fixed on this branch: buyer catalog joins only active tenant providers. |
| Model/provider ownership | Model sync relied on the composite foreign key for tenant ownership but did not reject inactive providers before persisting mappings. | Medium | Fixed on this branch: model sync preflights all provider IDs against active providers scoped to the requested tenant. |
| Request body resource limits | JSON parsing in Worker routes did not consistently cap bytes before materializing JSON. | Medium | Fixed on this branch: streaming bounded JSON parsing, 1 MiB default and explicit 9 MiB chat allowance. |
| Authenticated response caching | JSON API responses and SSE responses did not consistently prohibit intermediary/browser caching. | Low | Fixed on this branch: `Cache-Control: no-store` for JSON and `no-store, no-cache, must-revalidate` for SSE. |

## Existing controls confirmed by source review

- Tenant admin sessions are checked against the tenant ID in the route and active tenant membership, identity, and tenant status.
- Platform authorization uses legacy platform session rows with null tenant and admin membership.
- Provider reads, updates, deletes, tests, discovery, and chat model resolution include tenant ownership constraints.
- Provider API tokens are stored as tenant/provider-bound AES-256-GCM envelopes with HKDF-derived keys and authenticated associated data.
- Provider list and model discovery responses do not return stored API tokens.
- Provider URLs require HTTPS, reject userinfo, non-standard ports, IP literals, and reserved local/internal DNS suffixes; upstream requests use manual redirect handling.
- Provider discovery response bodies are size limited and model count is bounded.
- Model default/fallback constraints are checked in Worker code and reinforced by D1 indexes/triggers.
- Chat payloads validate message roles/content and constrain image count, text bytes, and token count.
- Tenant-scoped buyer sessions join voucher and session records on tenant identity.
- Voucher activation, migration, and renewal paths use conditional tenant-scoped updates and guarded D1 batches.

## Remaining validation / residual risks

These items are not represented as passed solely from static review:

1. **Staging/live SSRF and DNS-rebinding validation** — the repository contains live test scripts, but this branch does not run a staging/live test. Confirm that Cloudflare egress controls reject DNS answers resolving to private, loopback, link-local, and metadata addresses for configured provider hosts.
2. **Chat abuse controls** — provider chat requests do not currently have a dedicated per-tenant/per-buyer request or token budget. Define an explicit product policy before implementing rate limits or quotas; activation limits are not an appropriate substitute.
3. **Operational secret posture** — verify Cloudflare secret presence, separation, rotation, and access policy through an approved account audit. No secret values are read or changed as part of this code audit.
4. **Role policy confirmation** — source enforces owner/admin/operator write access and owner/admin provider deletion. Confirm whether multiple owners per tenant and platform-issued owner assignments are intended policy.
5. **External provider trust** — public HTTPS URL validation and redirect blocking do not make a user-configured provider trustworthy. Tenant admins remain responsible for provider selection and API-key custody.
6. **Production migration/deployment** — no production D1 migration or Worker deployment is authorized or performed by this audit.

## Verification

Run the Worker CI contract suite on the pull request before treating the code changes as verified. Staging/live tests and production operations remain separate approval gates.
