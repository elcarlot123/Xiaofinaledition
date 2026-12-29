# JOB 2 — Multi-Tenant Worker Operations

## Locked decisions
- Seller Admin credentials are per-admin and memberships are tenant-scoped.
- Existing ZephRouter data is assigned to `seller_001` / Xiao Official.
- Voucher activation is one-time. A voucher binds to one Device ID on its first successful activation.
- Seller Admin sessions last 30 days and are not Device-ID-bound.
- Voucher expiry is measured from voucher creation.
- The existing 15-minute voucher recovery window is separate from generation cooldown.

## Required Worker configuration
Configure these values in the Cloudflare Worker environment. Never commit actual secret values.

- `PROVIDER_ENCRYPTION_ROOT`: 32 random bytes as 64 hex characters.
- `ADMIN_CREDENTIAL_ENCRYPTION_KEY`: a different 32 random bytes as 64 hex characters.
- `PROVIDER_HOST_ALLOWLIST`: comma-separated exact hostnames approved by the Platform Owner, with no scheme, path, wildcard, or port. For example: `api.example.com,relay.example.net`.
- Keep `ADMIN_HMAC_SECRET`, `SESSION_SIGNING_SECRET`, `VOUCHER_PEPPER`, and `VOUCHER_RECOVERY_KEY` independent.

Provider Base URLs must use HTTPS and their hostname must exactly match an entry in `PROVIDER_HOST_ALLOWLIST`. Private/local IP literals, metadata hosts, credentials in URLs, nonstandard ports, and redirects are rejected. A hostname not on the Platform Owner allowlist cannot be used for provider CRUD, provider tests, or chat routing. Update the allowlist only after verifying the provider host out of band.

## D1 migrations
Apply in order to a backed-up staging database:
1. Existing baseline schema from `schema.sql`.
2. `migrations/0003_multi_tenant.sql`.
3. `migrations/0004_tenant_buyers.sql`.

Do not run these migrations against production until the production schema, migration history, backup, and legacy row counts have been independently checked and the owner explicitly approves.

## Validation commands
From the repository root:
- `python3 cloudflare-worker/test/multitenant_smoke.py`
- `npx tsx --test cloudflare-worker/test/crypto_contract.test.mjs`
- `npx tsc --noEmit --target ES2022 --module ESNext --moduleResolution Bundler --skipLibCheck --types @cloudflare/workers-types cloudflare-worker/src/index.ts cloudflare-worker/src/tenant.ts cloudflare-worker/src/crypto.ts`
- `npx wrangler@4 deploy --dry-run --outdir /tmp/xiao-worker-check --config cloudflare-worker/wrangler.toml`

The dry-run bundles the Worker only; it is not a deployment. CI runs the type-check, dry-run bundle, D1-compatible migration/isolation test, and cryptographic contract tests.

## Safety boundary
The JOB 2 feature branch is not deployed. Production D1 is not migrated. The Android APK and UI are unchanged. No merge to `main` is performed by this work.
