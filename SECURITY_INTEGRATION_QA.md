# XIAO AI — JOB 6 SECURITY, INTEGRATION & FINAL QA MATRIX

Checkpoint: 2026-12-29
Branch: `feature/job6-security-integration-qa`
Acceptance status: **BLOCKED / NOT RELEASE READY**

This document separates tests already evidenced in earlier checkpoints from tests that must be rerun against the current stacked JOB 3–5 candidate. A green build, unit test, Wrangler dry-run, or historical staging run is not a substitute for current-version staging HTTP E2E or physical Android runtime verification.

## Safety / deployment boundary

- No production Worker, production D1, production secret, or production deployment is authorized by this branch.
- Production D1 schema drift is currently confirmed: production Worker version 21 is active, but production D1 still records only migration 0001 and lacks the tenant schema. Do not deploy, migrate, rotate secrets, or rollback production.
- Staging Worker/D1 must be re-identified before testing. Historical identifiers were Worker `xiao-api-pro-relay-job2-staging` and D1 `xiaoapipro-job2-staging` (`ea644ead-d6ae-4bc1-81e0-aa35e41b38e6`); verify live bindings again before any staging action.
- Staging workflow is now manual-only and requires the exact `DEPLOY_STAGING` confirmation. It applies pending staging migrations and deploys the current JOB2 candidate before live tests. It has not been dispatched in this session; staging remains on its prior version and migration 0008 is still unapplied.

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
| Voucher | Create/activate/migrate/recovery/refresh lifecycle | Staging HTTP + Android runtime | PARTIAL / NOT RUN current staging | PR #32 integrates Android v2 Admin voucher create/list/package sync and buyer refresh. Revalidate against staging; local Room history/package data still needs tenant scoping. Refresh revalidates and returns unchanged expiry; it does not extend TTL. |
| Voucher | TTL starts at creation time | Staging HTTP + DB | NOT RUN current combined candidate | Created/expires timestamps and elapsed-time assertion |
| Admin | HMAC timestamp, nonce, replay and revocation | Staging HTTP | NOT RUN current combined candidate | Replayed nonce denied; revoked session denied |
| Admin | 30-day session, no Device ID coupling | Staging HTTP | NOT RUN current combined candidate | Session works across device IDs; expires/revokes by server |
| Provider | Credential ciphertext and tenant isolation | Unit + staging D1/HTTP | PASS-HISTORICAL unit; NOT RUN current staging | Ciphertext-only DB row; wrong tenant can't decrypt/use credential |
| Provider | Real provider connection and dynamic discovery | Real admin-entered credential + staging Worker | BLOCKED | Requires Admin to enter valid provider Base URL/API token; do not fabricate |
| Provider | SSRF/private IP/link-local/redirect | Unit + staging egress/live DNS rebinding | PASS-HISTORICAL for earlier Worker; NOT RUN current | Current Worker DNS-rebinding/redirect proof and zero upstream private hit |
| Chat | Tenant SSE streaming/default/fallback/vision | Unit + staging HTTP | PASS-HISTORICAL contract only; NOT RUN current HTTP | SSE trace, same-tenant fallback only, JSON vision payload |
| Android | Room voucher history encrypted at rest and tenant-isolated | Robolectric + migration test | PASS-HISTORICAL encryption; tenant scope pending main | PR #33 proposes schema v5 tenant_id migration and DAO isolation; reconcile with PR #32 and rerun on main candidate |
| Android | Tenant package catalog/history isolation | Room + Android runtime | BLOCKED | Local voucher package table/catalog and Admin history in main still need tenant_id scoping; buyer catalog still needs v2 `/v2/client/packages` integration |\n| Android | Manual provider setup and model selector | Android runtime | NOT RUN | Install/run and exercise Admin UI with actual test tenant/provider |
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

1. Buyer refresh: Worker v2 exposes `POST /v2/vouchers/refresh`, and PR #32 now integrates it in Android. It revalidates the current buyer session/device binding and returns the unchanged voucher expiry; it does not extend voucher TTL. Current staging HTTP E2E is still required.
2. Tenant Admin voucher management: PR #32 now integrates tenant-scoped v2 voucher list/create and package sync in Android. Remaining gaps are local package catalog tenant scoping, buyer package catalog migration from `/v1/voucher/packages` to `/v2/client/packages`, and Room Admin voucher history tenant isolation. PR #33 contains the proposed history migration/DAO fix but must be reconciled with PR #32 before merging.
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
- Main: `2e8a388d4cd2a9c8b193a97b1dae0d7e16089def` (PR #32 merge; includes PR #31).
- JOB 6 branch at last verified checkpoint: `bcdbd4dabf6c108b6e8408f070ff41fd5a147de9`; it must be reconciled with main `2e8a388d4cd2a9c8b193a97b1dae0d7e16089def` before final CI.
- PR #30 remains open (not Draft); this QA branch has not been merged.

### Production deployment governance finding

- Production workflow run #20: `52490160678`, push event for PR #31 merge commit `6ca7f099243dedf8a66f2f452e967e86f9497681`.
- Previous SHA: `025ce8891d20cc3884debd964c72e6a626fb7932`.
- `CONFIRM_PRODUCTION_DEPLOY` was empty, but the workflow selected deployment because Worker source changed.
- `Deploy Worker via Wrangler` completed successfully.
- Cloudflare read-only inspection shows production Worker version 21, version ID `1bc0e584-5c84-4c83-8d56-c8531cd6ff7e`, active at 100%.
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
- PR #31 updated the staging workflow to manual-only, added `DEPLOY_STAGING` confirmation, migration application, candidate deployment, and removed the ZephRouter-only allowlist/secret requirement. The workflow has not been dispatched; staging Worker remains version 12 and D1 still lacks migration 0008.

### JOB 6 branch safety change

- The JOB 6 branch contains a manual-only production deployment workflow with required `DEPLOY_PRODUCTION` confirmation; `main` still has the automatic `push` trigger because PR #30 remains unmerged.
- The manual-only production workflow change has not yet been merged to `main`; the production workflow remains push-triggered there. The latest PR #30 branch must complete CI after reconciliation.
- This safety change is not on `main`; it has not changed or deployed production.
- The branch was reconciled with the latest main and PR #30 returned to a clean mergeable state. CI for the reconciled branch must finish before this change can be marked verified by CI.


## 2026-12-29 — Critical deploy hotfix and latest JOB 6 CI

### Production deployment safety — current state

- Main still contains the automatic `push: main` deployment trigger. This remains an active risk until the hotfix is merged.
- Focused hotfix PR #36: https://github.com/elcarlot123/Xiaofinaledition/pull/36
- Hotfix branch: `hotfix/disable-auto-production-deploy`
- Hotfix head: `f22e713625eaa61a21ee309047b4abd627cec247`
- Diff is one file only: `.github/workflows/deploy-worker.yml`.
- The production `push` trigger is removed. The only event is `workflow_dispatch`, with required `DEPLOY_PRODUCTION` input and GitHub `production` Environment.
- YAML parse passed; `workflow_dispatch` exists and `push` does not.
- Android CI run `52491606778` completed successfully, including unit tests/lint, single-APK assemble and artifact verification. This CI does not execute a production deployment.
- PR #36 is open and mergeable, not merged. Required reviewers for GitHub Environment `production` still need to be configured by a repository administrator before future deployment dispatch.

### JOB 6 latest candidate CI

- JOB 6 branch latest workflow alignment commit: `15ae22df6a88507183fa4162bfbbf82dfa872ecf`.
- Worker CI run `52491936533`: PASS. It type-checked and bundled production/staging Worker configs without deployment, then passed local SQLite migration/isolation smoke tests, provider encryption, tenant routes, provider URL/SSRF policy contracts, dynamic model discovery, model fallback/default, and legacy voucher migration contract tests.
- The migration/isolation log explicitly reports: `PASS: legacy mapping, tenant-local package IDs, tenant/package/buyer/session isolation, provider/model isolation, tenant default/fallback constraints, admin credential scoping.`
- This is an offline SQLite compatibility test; it is not proof that migrations 0003–0008 have run on live staging or production D1.
- Android CI run `52491936487` was still in progress at this checkpoint; do not mark the exact combined candidate fully green until it completes.
- PR #30 remains open and mergeable. Its production workflow is now aligned with the manual-only protected workflow from PR #36, so it will not reintroduce the old push trigger or remove the environment gate.

### Production D1 live read-only verification

- Production D1 `xiaoapipro` still has only migration `0001_add_voucher_generator_idempotency.sql`.
- The five tenant core tables `tenants`, `tenant_admins`, `tenant_providers`, `tenant_models`, and `buyer_accounts` are absent.
- This confirms production schema drift against the deployed tenant-aware Worker. Production remains **NO-GO**.
- No production migration, deployment, secret update, or rollback was performed. Do not attempt production migrations until baseline row counts, schema compatibility, backup/restore, and staging HTTP E2E are established and the owner gives separate explicit authorization.



## 2026-12-29 — Production deploy guard strengthened

### Production deployment control
- Focused safety PR #36: https://github.com/elcarlot123/Xiaofinaledition/pull/36
- Hotfix branch head: `6b8f66b99d8895523e709ebf47586ebe599aee89`.
- Exact workflow re-read from the branch confirms: `push` trigger absent; `workflow_dispatch` only; exact `DEPLOY_PRODUCTION` confirmation required; job assigned to GitHub Environment `production`; read-only contents permission; checkout does not persist credentials.
- Added fail-closed, read-only remote D1 preflight using Wrangler. It requires applied migrations 0001 and 0003–0009, including the voucher renewal receipt migration 0009. It blocks the production deploy if the D1 migration ledger query fails or any required entry is missing.
- Android CI for the latest hotfix head: run `52494308133` PASS (JDK 21, unit tests/lint, one APK assemble and artifact verification). No Worker deployment or D1 write is run by this CI.
- PR #36 remains open and unmerged. Required reviewers must still be configured on the GitHub `production` Environment by an administrator.
- The D1 preflight is intentionally expected to fail against current production because live D1 only reports migration 0001. The production Worker deploy is therefore blocked until the tenant schema has been safely migrated and verified.

### JOB 6 consistency
- The identical protected manual-only workflow and D1 migration preflight have also been copied to `feature/job6-security-integration-qa` at commit `f53ccb6332ca69968740d67ab38146099846f790`, so PR #30 does not carry a weaker production deploy workflow.
- PR #30 remains a draft and must not be treated as production authorization or release approval.

### Voucher renewal follow-on
- Renewal implementation is in PR #39: https://github.com/elcarlot123/Xiaofinaledition/pull/39
- Branch `feature/voucher-renewal-same-device-verified`, head `d2cd764389b5dbe0aa4951ae53adb16cb1a1d920`.
- Worker CI run `52494512134` and Android CI run `52494512158` are in progress at this checkpoint. Older Worker CI run `52493832265` passed before the small Android mock fix; use the newer full PR run as final acceptance evidence.
- Android fake `VoucherApiService` now implements the new `renewTenantVoucher` method to keep unit-test compilation complete.
- Renewal remains restricted to a live buyer session; expired/hard-locked sessions require a separate recovery design and are not supported by this endpoint.



## 2026-12-29 — Final CI evidence refreshed

- PR #36 hotfix current head `6b8f66b99d8895523e709ebf47586ebe599aee89`: Android CI run `52494308133` completed **success**. It passed unit tests/lint, assembled one Debug APK, verified one artifact and uploaded it. Workflow remains unmerged; automatic deploy is still active on `main` until the safety PR is merged.
- PR #39 voucher renewal candidate current head `d2cd764389b5dbe0aa4951ae53adb16cb1a1d920`: Worker CI run `52494512134` and rerun `52494555202` completed **success**. Android CI run `52494512158` and rerun `52494555180` completed **success**; JDK 21, security source scan, unit tests/lint, single Debug APK assemble, one-artifact verification and upload all passed.
- Debug APK artifact from Android CI: `xiao-api-pro-debug-universal`, artifact ID `18132829820`, SHA-256 `7653e6c66ddf87e0b595fbac566e1d48562451654a2406861c46f6a19830c76d`. Debug artifact only; not a signed Release APK.
- PR #39 remains open, unmerged and mergeable. Do not infer staging or live HTTP E2E from these CI results.
- JOB6 branch workflow CI after copying the strengthened deploy workflow: Worker CI run `52494707931` completed **success**. Android CI run `52494707979` was queued at this checkpoint.
- Production live D1 has not changed; migration 0001 is still the only recorded migration. The new deploy preflight is therefore expected to block dispatch until an approved migration plan is completed and verified.
- No production deploy, D1 write/migration, production secret update, rollback, or PR merge occurred.



## 2026-12-29 — D1 deploy preflight strengthened with live table checks

- Production deploy workflow now checks both required migration names and actual tables via read-only remote Wrangler D1 queries.
- Required applied migrations: 0001 and 0003–0009.
- Required live tables: `tenants`, `tenant_admins`, `tenant_providers`, `tenant_models`, `buyer_accounts`, `voucher_renewals`.
- Any CLI/JSON/query failure or missing migration/table exits non-zero before Worker deployment.
- Identical workflow SHA `6514873edcfe142cf5be4162427e3f33aad9f545` copied to the JOB6 branch; commit `b127637e2cf442a762ee328a747fb409eb0e6183`.
- PR #36 current head `38bb058ff56cb65dc5af4124948430259f0e025f`; fresh Android CI `52495057354` pending at time of this note.
- JOB6 PR #30 current head `b127637e2cf442a762ee328a747fb409eb0e6183`; Worker CI `52495069618` queued and Android CI `52495069622` pending.
- No production deploy, D1 write, migration or secret changes were performed.



## 2026-12-30 — Reconciliation baseline after PR #43

### Exact candidate and scope
- Reconciliation branch: `reconcile/pr30-job6-security-qa`.
- Baseline `main`: `0c1f03ee47af8ef05c886839e310f8454582c5cc` (PR #43 squash merge).
- PR #30 remains open and **HOLD**; this branch is a separate reconciliation candidate and is not a merge authorization.
- Only the four files that differed between PR #30 and current `main` are in scope for this reconciliation.

### Production deployment preflight
- Production Worker workflow remains manual-only (`workflow_dispatch`) and requires the exact `DEPLOY_PRODUCTION` confirmation.
- The read-only D1 preflight now requires migrations 0001–0009, including `0009_voucher_renewal_receipts.sql`.
- The table preflight retains the current `main` tenant/Admin table checks and additionally requires `voucher_renewals`.
- This workflow change only strengthens the pre-deploy read-only guard. It does not apply migrations or deploy anything. Production migration 0009 remains NOT RUN and is not authorized.

### CI and acceptance boundaries
- Worker CI may run only its TypeScript, dry-run bundle, local SQLite and contract checks. These do not deploy or mutate remote D1.
- Android CI may run only the normal unit-test/lint and APK build/artifact verification workflow.
- Staging deploy/live HTTP/DNS-rebinding workflows are not authorized and must not be dispatched.
- No staging or production deployment, remote D1 mutation, secret change, rollback, or production migration was performed as part of this reconciliation.
- Historical PASS results remain historical unless a fresh run on the exact reconciliation SHA proves otherwise. Staging HTTP E2E, real provider credential/discovery, and Android device/runtime acceptance remain NOT RUN/BLOCKED as applicable.

### Current decision
**HOLD / NOT RELEASE READY.** Reconciliation CI is evidence for the changed candidate only; it is not approval to merge PR #30, deploy, migrate D1, or release an APK.
