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
| Voucher | Create/activate/migrate/recovery/refresh lifecycle | Staging HTTP | BLOCKED / NOT RUN | Tenant Admin voucher create and buyer renewal contracts are incomplete |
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

1. Tenant buyer refresh/renewal: current Worker v2 does not expose a verified voucher session refresh endpoint. Android checks the buyer session through `GET /v2/client/config`; that verifies session use but does not extend the TTL.
2. Tenant Admin voucher management: Android voucher creation/history still needs complete tenant-scoped API contract and implementation; no legacy global voucher endpoint should be used for tenant Admin.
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
