# Isolated DNS-rebinding lab

This harness is intentionally separate from the existing staging Worker and D1.

## Safety boundary

- The script refuses any Worker name other than `xiao-security-dns-rebinding-lab-20261231`.
- It verifies that the supplied D1 UUID resolves to `xiao-security-dns-rebinding-lab-20261231`.
- It writes provider URL fixtures only to that verified lab D1.
- It does not write Worker secrets, deploy Worker versions, or access the existing staging D1.
- Do not point this script at any shared or production resource.

## Required pre-provisioning

The dedicated lab Worker still needs to be created and configured separately. Seed only the lab D1 with a dedicated tenant, buyer session, provider and model fixture. Configure the lab Worker secrets out-of-band; never put secret values in this repository.

Required environment variables:

- `CLOUDFLARE_ACCOUNT_ID`
- `CLOUDFLARE_API_TOKEN` (D1 Read/Write and Workers Scripts Read only for this harness)
- `D1_DATABASE_ID` (UUID of the dedicated lab D1)
- `DNS_REBINDING_WORKER_NAME`
- `DNS_REBINDING_WORKER_URL`
- `DNS_REBINDING_SESSION_TOKEN`
- `DNS_REBINDING_DEVICE_HASH` (64 hex characters)
- `DNS_REBINDING_MODEL_ID`
- `DNS_REBINDING_TENANT_ID`
- `DNS_REBINDING_PROVIDER_ID`

Run from `cloudflare-worker`:

```sh
node test/dns_rebinding_isolated.mjs
```

The test reports PASS only when at least one probe returns the expected Cloudflare 530 private-address block and no probe succeeds upstream. Any other result is inconclusive/failing, not proof of DNS-rebinding protection.

The older `dns_rebinding_live.mjs` remains unsafe for shared staging: it mutates Worker secrets and deploys a version. Do not run it.
