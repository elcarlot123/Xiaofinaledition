# JOB 2 — Multi-Tenant Worker Operations

## Active Cloudflare resources

This repository is configured to use only the isolated JOB2 staging resources:
- Worker: `xiao-api-pro-relay-job2-staging`
- D1 database: `xiaoapipro-job2-staging`
- D1 database ID: `ea644ead-d6ae-4bc1-81e0-aa35e41b38e6`
- Worker URL: `https://xiao-api-pro-relay-job2-staging.elcarlot123.workers.dev`

Use `cloudflare-worker/wrangler.staging.toml` for Wrangler commands. Do not add a second Worker or D1 binding to this repository's deployment workflows. Configure secret values directly in the active staging Worker environment; never commit actual secret values.

## Locked decisions
- Seller Admin credentials are per-admin and memberships are tenant-scoped.
- Existing ZephRouter data is assigned to `seller_001` / Xiao Official.
- Voucher activation is one-time. A voucher binds to one Device ID on its first successful activation.
- Seller Admin sessions last 30 days and are not Device-ID-bound.
- Voucher expiry is measured from voucher creation.
- The existing 15-minute voucher recovery window is separate from generation cooldown.

## Required Worker configuration
- `PROVIDER_ENCRYPTION_ROOT`: 32 random bytes as 64 hex characters.
- `ADMIN_CREDENTIAL_ENCRYPTION_KEY`: a different 32 random bytes as 64 hex characters.
- Do not configure a single-provider `PROVIDER_HOST_ALLOWLIST` as the provider policy. Provider hosts are entered by each tenant Admin and are validated as public HTTPS origins at request time.
- Keep `ADMIN_HMAC_SECRET`, `SESSION_SIGNING_SECRET`, `VOUCHER_PEPPER`, `VOUCHER_RECOVERY_KEY`, `PROVIDER_ENCRYPTION_ROOT`, and `ADMIN_CREDENTIAL_ENCRYPTION_KEY` independent.

Tenant provider Base URLs must use HTTPS on port 443, contain no URL credentials, and use a public DNS hostname (not an IP literal or reserved local/internal suffix). The Worker rejects unsafe names and every provider request uses manual redirect handling; Cloudflare Workers' outbound network must also reject DNS resolutions to private, loopback, and link-local addresses. Keep the live DNS-rebinding test in the staging acceptance suite. Do not add an allowlist that limits all tenants to ZephRouter or another single provider. The legacy `/v1/chat/stream` path is compatibility-only; JOB 5 must move Android chat to the authenticated tenant `/v2/chat/completions` contract before the legacy global provider path can be retired. The legacy `/v1/voucher/migrate` route consumes its migration code in the same D1 batch as voucher rebind and session issuance; a failed rebind cannot burn the code.

## Implemented /v2 endpoint groups
- Platform tenant provisioning: `GET/POST /v2/platform/tenants`, Seller Admin provisioning: `POST /v2/platform/tenants/:tenantId/admins`.
- Seller Admin auth/session: `POST /v2/admin/auth/challenge`, `POST /v2/admin/auth/verify`, `GET /v2/admin/session`, `POST /v2/admin/logout`.
- Provider and model management: tenant-scoped provider CRUD, provider test, and model catalog management.
- Packages, vouchers and buyers: tenant-scoped package sync, voucher issue/list, buyer list, and one-time migration-code issue at `POST /v2/admin/tenants/:tenantId/vouchers/:voucherId/migration-code`.
- Buyer routes: `POST /v2/vouchers/activate`, `POST /v2/vouchers/refresh`, `POST /v2/vouchers/migrate`, `GET /v2/client/config`, `GET /v2/models`, and `POST /v2/chat/completions`.
- Migration codes are one-time and expire after 15 minutes. Issuing a new code invalidates earlier unused codes for that voucher. Migrating a device rebinds the voucher and revokes prior sessions.
- Package synchronization deactivates omitted packages instead of deleting them. Package IDs use a tenant-local composite key, so different sellers may independently use IDs such as `basic` or `premium`. Referenced package rows cannot be deleted or moved to another tenant.
- Voucher activation is rate-limited to five attempts per username and ten per source IP in a rolling 15-minute window. This is abuse protection, not a voucher-generation cooldown.
- Device migration consumes the one-time code in the same D1 batch as voucher rebind and session issuance.

## D1 migrations
Apply in order to the active staging database:
1. Existing baseline schema from `schema.sql`.
2. `migrations/0003_multi_tenant.sql`.
3. `migrations/0004_tenant_buyers.sql`.
4. `migrations/0005_tenant_immutability_and_package_safety.sql`.
5. `migrations/0006_tenant_scoped_package_ids.sql` (rebuilds `voucher_packages` with `PRIMARY KEY (tenant_id,id)`).
6. `migrations/0007_tenant_integrity_and_idempotency.sql` (makes idempotency keys tenant-local and closes missing tenant-reference integrity gaps).
7. `migrations/0008_tenant_model_fallback.sql` (adds optional tenant-scoped fallback model selection and DB constraints).
8. `migrations/0009_voucher_renewal_receipts.sql` (records a unique, tenant-scoped receipt for each consumed renewal voucher so retries cannot extend twice).

## Validation commands
From the repository root:
- `python3 cloudflare-worker/test/multitenant_smoke.py`
- `npx tsx --test cloudflare-worker/test/crypto_contract.test.mjs`
- `npx tsx --test cloudflare-worker/test/tenant_route_contract.test.mjs`
- `npx tsx --test cloudflare-worker/test/provider_url_contract.test.mjs`
- `npx tsx --test cloudflare-worker/test/provider_discovery_contract.test.mjs`
- `npx tsx --test cloudflare-worker/test/tenant_model_selection_contract.test.mjs`
- `npx tsx --test cloudflare-worker/test/legacy_migration_contract.test.mjs`
- `npx tsc --noEmit --target ES2022 --module ESNext --moduleResolution Bundler --skipLibCheck --types @cloudflare/workers-types cloudflare-worker/src/index.ts cloudflare-worker/src/tenant.ts cloudflare-worker/src/crypto.ts`
- `npx wrangler@4 deploy --dry-run --outdir /tmp/xiao-worker-staging-check --config cloudflare-worker/wrangler.staging.toml`

The dry-run bundles the staging Worker only; it is not a deployment. CI validates only `wrangler.staging.toml`, then runs the type-check, D1-compatible migration/isolation test, cryptographic contract tests and tenant route contract tests.

## Safety boundary
This repository's Cloudflare deployment workflow targets staging only. It does not deploy automatically; the manual workflow requires the exact `DEPLOY_STAGING` confirmation. No migration or deployment is run by a code change or pull request.
