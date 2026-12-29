# XIAO AI — JOB 6 SECURITY, INTEGRATION & FINAL QA MATRIX

Checkpoint: 2026-12-29
Branch: `feature/job6-security-integration-qa`
Acceptance status: **BLOCKED / NOT RELEASE READY**

This document separates tests already evidenced in earlier checkpoints from tests that must be rerun against the current stacked JOB 3–5 candidate. A green build, unit test, Wrangler dry-run, or historical staging run is not a substitute for current-version staging HTTP E2E or physical Android runtime verification.

## Safety / deployment boundary

- No production Worker, production D1, production secret, or production deployment is authorized by this branch.
- Production D1 schema drift was previously observed: the current Worker tenant code expects tenant tables/columns while the production D1 schema inspection did not show the tenant migration set. Do not deploy or migrate production.
- Staging Worker/D1 must be re-identified before testing. Historical identifiers were Worker `xiao-api-pro-relay-job2-staging` and D1 `xiaoapipro-job2-staging` (`ea644ead-d6ae-4bc1-81e0-aa35e41b38e6`); verify live bindings again before any staging action.
- Staging migration/deploy is not automatically authorized by this job prompt's production restrictions; use an approved manual staging workflow only after current resource/secret isolation checks. Never reference production secrets.

## Evidence carried forward (historical, not current-candidate acceptance)

| Test | Historical result | Evidence scope | Current JOB 6 disposition |
|---|---|---|---|
| Concurrent voucher activation | PASS | Real staging D1 / conditional update race, exactly one activation won ([1,0]) | RERUN against current Worker + D1 |
| Two-tenant buyer HTTP authorization | PASS | Real staging Worker/D1, tenant separation, wrong-device and unauthenticated requests denied | RERUN against current Worker + D1 |
| DNS rebinding | PASS | Real staging Worker, 12 hosts, private answers blocked; 7 private resolutions rejected, no upstream HTTP 200 | RERUN against current Worker version |
| Worker TypeScript / Wrangler dry-run | PASS | GitHub Actions CI on earlier JOB 3/4 commits | RERUN on current JOB 6 head |
| Provider URL / model discovery / model fallback contract tests | PASS | Unit/contract tests on JOB 3/4 branches | RERUN on current head |
| Android Room encrypted voucher history + Debug APK | PASS | Robolectric/CI on JOB 4 head | RERUN on current combined head |

## Current acceptance matrix

Status vocabulary:
- `PASS-HISTORICAL`: test evidence exists, but is not against the current combined candidate.
- `PASS-CURRENT`: test passed against the exact current candidate SHA and required environment.
- `NOT RUN`: no qualifying evidence yet.
- `BLOCKED`: required system, credentials, or environment not available/approved.
- `FAIL`: test ran and failed.

| Area | Test | Required test level | Current status | Acceptance evidence required |
|---|---|---|---|---|
| Database | Migrations 0003–0008 apply cleanly | Isolated D1 + staging D1 | PASS-HISTORICAL / NOT RUN current staging | Migration logs, schema snapshot, foreign_key_check |
| Database | Foreign key integrity | Isolated D1 + staging D1 | PASS-HISTORICAL / NOT RUN current staging | Empty `PRAGMA foreign_key_check` |
| Tenant | Two independent tenant rows/credentials/models | Staging D1 | PASS-HISTORICAL | Current tenant-scoped DB query proof |
| Tenant | Wrong-tenant Admin session and provider CRUD denied | Staging HTTP | NOT RUN | HTTP negative tests for every mutation/read path |
| Tenant | Wrong-tenant buyer config/chat denied | Staging HTTP | PASS-HISTORICAL | Rerun with current provider/model migration |
| Voucher | Concurrent activation race | Staging D1 real concurrency | PASS-HISTORICAL | Exactly one conditional update/activation succeeds |
| Voucher | Single Device ID binding; second device rejected | Staging HTTP | PASS-HISTORICAL (activation path) | Current request/response trace |
| Voucher | Create/activate/migrate/recovery/refresh lifecycle | Staging HTTP | BLOCKED / NOT RUN | Worker v2 create/list/migration-code/refresh routes exist; Android still uses legacy v1 Admin voucher creation/package sync and has not completed tenant-scoped integration or live E2E. Refresh validates the session and returns unchanged expiry; it does not extend TTL. |
| Voucher | TTL starts at creation time | Staging HTTP + DB | NOT RUN current combined candidate | Created/expires timestamps and elapsed-time assertion |
| Admin | HMAC timestamp, nonce, replay and revocation | Staging HTTP | NOT RUN current combined candidate | Replayed nonce denied; revoked session denied |
| Admin | 30-day session, no Device ID coupling | Staging HTTP | NOT RUN current combined candidate | Session works across device IDs; expires/revokes by server |
| Provider | Credential ciphertext and tenant isolation | Unit + staging D1/HTTP | PASS-HISTORICAL unit; NOT RUN current staging | Ciphertext-only DB row; wrong tenant can't decrypt/use credential |
| Provider | Real provider connection and dynamic discovery | Real admin-entered credential + staging Worker | BLOCKED | Requires Admin to enter valid provider Base URL/API token; do not fabricate |
| Provider | SSRF/private IP/link-local/redirect | Unit + staging egress/live DNS rebinding | PASS-HISTORICAL for earlier Worker; NOT RUN current | Current Worker DNS-rebinding/redirect proof and zero upstream private hit |
| Chat | Tenant SSE streaming/default/fallback/vision | Unit + staging HTTP | PASS-HISTORICAL contract only; NOT RUN current HTTP | SSE trace, same-tenant fallback only, JSON vision payload |
| Android | Room voucher history encrypted at rest | Robolectric | PASS-HISTORICAL | Verify current candidate after JOB 5 stack |
| Android | Manual provider setup and model selector | Android runtime | NOT RUN | Install/run and exercise Admin UI with actual test tenant/provider |
| Android | Buyer activation/migration/session persistence | Android runtime + staging HTTP | NOT RUN | Real device install logs and HTTP traces |
| Android | Attachment preview and persisted thumbnail/document cards | Android runtime + Room | BLOCKED / NOT IMPLEMENTED | Message attachment metadata/content must survive process restart |
| Android | PDF/DOCX extraction | Unit/instrumentation + runtime | PARTIAL / NOT RUN current | Representative PDF and DOCX files, text extraction assertion |
| Android | Voice-to-text editable-before-send flow | Android runtime | NOT IMPLEMENTED | Permission, recognition result, edit, then explicit send |
| Build | Debug APK | GitHub Actions | PASS-HISTORICAL | Current candidate artifact and exact SHA |
| Build | Release APK | GitHub Actions | NOT RUN | Signed-config-safe Release build; no private signing key exposed |
| Security | APK/source secret scanning | CI + built APK inspection | PASS-HISTORICAL source scan | Current candidate scan of source and APK contents |
| E2E | Android ↔ backend HTTP E2E | Physical/emulated Android + staging Worker/D1 | NOT RUN | Trace across activation, provider config, model discovery, chat stream |
| Governance | Production isolation / no deployment | Read-only Cloudflare + workflow review | PASS-HISTORICAL guard review; current recheck required | Confirm PR workflows do not deploy production |

## Known contract gaps that block acceptance

1. Buyer refresh: Worker v2 exposes `POST /v2/vouchers/refresh`; it validates the current buyer session/device binding and returns server time plus the unchanged voucher expiry. It does not extend voucher TTL. Android's tenant refresh path currently calls `refreshTenantBuyerConfig()` rather than this endpoint, so the v2 route still needs Android integration and HTTP E2E.
2. Tenant Admin voucher management: Worker v2 already exposes tenant-scoped voucher list/create and migration-code routes. Android currently sends voucher creation to legacy `/v1/admin/vouchers` and package management to `/v1/voucher/packages` plus `/v1/admin/voucher-packages`; these must migrate to the v2 tenant-scoped package/voucher endpoints. The local Room voucher history entity/DAO is also not tenant-scoped and must be isolated by `tenant_id` before multi-tenant Admin use.
3. Provider real-world verification: requires a real credential configured by an authorized Admin; no secret may be invented, checked in, or embedded in the APK.
4. Android attachment persistence and voice-to-text remain incomplete.
5. Production D1 schema drift prevents production release readiness. No production schema/deploy action may be taken without a separate explicit approval.

## GO / NO-GO decision

**NO-GO for merge as project completion, production deployment, and release APK.**

Permitted next work:
- Fix source and tests on feature branches.
- Run CI, isolated tests, and approved staging validation after re-verifying the live staging resources and secret independence.
- Update this file with immutable commit SHA, exact workflow run IDs, environment scope, and test result.

Do not change any `NOT RUN`, `BLOCKED`, or `PASS-HISTORICAL` entry to `PASS-CURRENT` without matching evidence for the exact combined candidate SHA.


## 2026-12-29 — Baseline recheck after JOB 5 merge

Exact observed baseline:
- Main: `025ce8891d20cc3884debd964c72e6a626fb7932` (PR #29 merge).
- JOB 6 branch: `e9c54901e661e7fa5ef534c5171edb0d57d0addf`.
- PR #30 remains open and Draft; this QA branch has not been merged.

### Production deployment governance finding

- Production workflow run #19: `52487147802`, push event for main commit `025ce8891d20cc3884debd964c72e6a626fb7932`.
- Previous SHA: `634211d9318a4aaab7311add6cc1cca4f327a303`.
- `CONFIRM_PRODUCTION_DEPLOY` was empty, but the workflow selected deployment because Worker source changed.
- `Deploy Worker via Wrangler` completed successfully.
- Cloudflare read-only inspection shows production Worker version 20, version ID `01c28554-34d8-40e0-a497-3e4ff6065ac6`, active at 100%.
- This was an automatic push-triggered production deployment, not a manually confirmed workflow dispatch. No production action was performed by this QA branch.

### Current production D1 and Worker binding evidence

- Production D1 `xiaoapipro` (`ee57f483-c436-42a6-8535-6df5287908ef`) still records only `0001_add_voucher_generator_idempotency.sql`; tenant tables such as `tenants`, `tenant_admins`, `tenant_providers`, and `tenant_models` are absent.
- Production Worker is bound to that production D1.
- Read-only Worker settings show secret binding names `ADMIN_HMAC_SECRET`, `SESSION_SIGNING_SECRET`, `VOUCHER_PEPPER`, `VOUCHER_RECOVERY_KEY`, and legacy `ZEPHROUTER_API_KEY`. `PROVIDER_ENCRYPTION_ROOT` and `ADMIN_CREDENTIAL_ENCRYPTION_KEY` were not present in the returned secret binding list. Secret values were not read.
- `PRAGMA foreign_key_check` returned zero rows, but this does not compensate for missing tenant migrations.
- Production remains **NO-GO**. Do not migrate, redeploy, rotate secrets, or rollback without separate explicit approval.

### Current staging evidence

- Staging Worker `xiao-api-pro-relay-job2-staging` is version 12.
- Staging D1 `xiaoapipro-job2-staging` (`ea644ead-d6ae-4bc1-81e0-aa35e41b38e6`) records migrations 0003–0007; migration 0008 is absent.
- Staging `PRAGMA foreign_key_check` returned zero rows.
- Staging Worker settings currently expose no secret bindings required for provider encryption. The staging Wrangler file and live Worker vars are not fully aligned.
- The staging workflow/source pin still targets the old JOB 2 branch and contains a stale ZephRouter-only allowlist assertion. It is not a valid current JOB 3–6 staging acceptance path.

### JOB 6 branch safety change

- The JOB 6 branch now contains a manual-only production deployment workflow with a required `DEPLOY_PRODUCTION` confirmation input; the automatic `push` trigger has been removed on this feature branch.
- YAML parsing, workflow trigger assertions, and embedded Bash syntax checks passed locally.
- This safety change is not on `main`; it has not changed or deployed production.
- The branch was reconciled with the latest main and PR #30 returned to a clean mergeable state. CI for the reconciled branch must finish before this change can be marked verified by CI.
