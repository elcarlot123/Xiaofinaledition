import test from "node:test";
import assert from "node:assert/strict";
import { handleTenantRoutes } from "../src/tenant.ts";

const cors = {"Access-Control-Allow-Origin":"https://test.example"};
const now = 1_800_000_000_000;
const adminToken = "a".repeat(64);
const buyerToken = "b".repeat(64);
const deviceHash = "c".repeat(64);

function fakeDb({adminTenant = null, buyerTenant = null, batchCalls = null, activationAttempts = 0, rateLimitState = new Map()} = {}) {
  return {
    prepare(sql) {
      return {
        bind(...args) {
          return {
            sql,
            args,
            async first() {
              if (sql.includes("FROM activation_rate_limits WHERE key_hash=?1")) {
                return rateLimitState.get(args[0]) ?? {key_hash:args[0],window_started_at_utc_ms:now,attempt_count:activationAttempts};
              }
              if (sql.includes("FROM admin_sessions s")) {
                return adminTenant && args[1] === adminTenant
                  ? {tenantId:adminTenant,adminId:"admin-1",role:"owner"}
                  : null;
              }
              if (sql.includes("FROM sessions s JOIN vouchers v")) {
                return buyerTenant
                  ? {tenantId:buyerTenant,voucherId:"voucher-1",deviceHash}
                  : null;
              }
              if (sql.includes("FROM tenants WHERE tenant_id=?1")) {
                return {slug:buyerTenant === "seller_002" ? "seller-two" : "xiao-official",display_name:buyerTenant === "seller_002" ? "Seller Two" : "Xiao Official"};
              }
              return null;
            },
            async all() {
              if (sql.includes("FROM activation_rate_limits")) {
                return {results:args.map(key_hash=>({key_hash,window_started_at_utc_ms:now,attempt_count:activationAttempts}))};
              }
              if (sql.includes("FROM voucher_packages")) {
                return {results:[{id:args[0]+"-pkg",name:"Package",duration_days:30,is_active:1}]};
              }
              if (sql.includes("FROM tenant_models")) {
                return {results:[{public_model_id:args[0]+"-model",display_name:"Allowed Model",is_default:1,sort_order:0}]};
              }
              return {results:[]};
            },
          async run() {
            if (sql.includes("INSERT INTO activation_rate_limits")) {
              const [keyHash, timestamp, windowMs] = args;
              const current = rateLimitState.get(keyHash);
              const expired = current && current.window_started_at_utc_ms <= timestamp - windowMs;
              rateLimitState.set(keyHash, {
                key_hash: keyHash,
                window_started_at_utc_ms: !current || expired ? timestamp : current.window_started_at_utc_ms,
                attempt_count: expired ? 1 : current ? current.attempt_count + 1 : activationAttempts + 1,
              });
            }
            return {meta:{changes:1}};
          },
          };
        },
      };
    },
    async batch(statements) {
      if (batchCalls) batchCalls.push(statements);
      return statements.map(() => ({meta:{changes:1}}));
    },
  };
}

function env(db) {
  return {
    DB:db,
    ADMIN_HMAC_SECRET:"d".repeat(64),
    SESSION_SIGNING_SECRET:"e".repeat(64),
    VOUCHER_PEPPER:"f".repeat(64),
    PROVIDER_ENCRYPTION_ROOT:"1".repeat(64),
    ADMIN_CREDENTIAL_ENCRYPTION_KEY:"2".repeat(64),
    VOUCHER_RECOVERY_KEY:"3".repeat(64),
  };
}

test("Seller Admin membership is checked against requested tenant", async () => {
  const db=fakeDb({adminTenant:"seller_001"});
  const request=new Request("https://worker.test/v2/admin/tenants/seller_002/packages",{
    method:"GET",headers:{"X-Admin-Proof":adminToken},
  });
  const response=await handleTenantRoutes(request,env(db),cors,now);
  assert.equal(response.status,403);
});

test("Seller Admin can read packages in its own tenant", async () => {
  const db=fakeDb({adminTenant:"seller_001"});
  const request=new Request("https://worker.test/v2/admin/tenants/seller_001/packages",{
    method:"GET",headers:{"X-Admin-Proof":adminToken},
  });
  const response=await handleTenantRoutes(request,env(db),cors,now);
  assert.equal(response.status,200);
  const body=await response.json();
  assert.equal(body.packages[0].id,"seller_001-pkg");
  assert.equal(body.packages[0].is_active,1);
});

test("Buyer tenant is derived from session, not caller query parameters", async () => {
  const db=fakeDb({buyerTenant:"seller_001"});
  const request=new Request("https://worker.test/v2/models?tenant_id=seller_002",{
    method:"GET",headers:{Authorization:"Bearer "+buyerToken,"X-Device-ID":deviceHash},
  });
  const response=await handleTenantRoutes(request,env(db),cors,now);
  assert.equal(response.status,200);
  const body=await response.json();
  assert.equal(body.models[0].public_model_id,"seller_001-model");
});

test("Buyer package catalog is scoped to the authenticated tenant", async () => {
  const db=fakeDb({buyerTenant:"seller_001"});
  const request=new Request("https://worker.test/v2/client/packages?tenant_id=seller_002",{
    method:"GET",headers:{Authorization:"Bearer "+buyerToken,"X-Device-ID":deviceHash},
  });
  const response=await handleTenantRoutes(request,env(db),cors,now);
  assert.equal(response.status,200);
  const body=await response.json();
  assert.equal(body.packages[0].id,"seller_001-pkg");
  assert.equal(body.packages[0].is_active,true);
  assert.equal(typeof body.packages[0].is_active,"boolean");
  assert.equal(body.server_utc_ms,now);
});

test("Unauthenticated buyer cannot read tenant package catalog", async () => {
  const response=await handleTenantRoutes(
    new Request("https://worker.test/v2/client/packages"),
    env(fakeDb()),
    cors,
    now,
  );
  assert.equal(response.status,401);
});

test("Unauthenticated buyer cannot read model catalog", async () => {
  const response=await handleTenantRoutes(
    new Request("https://worker.test/v2/models"),
    env(fakeDb()),
    cors,
    now,
  );
  assert.equal(response.status,401);
});

test("Voucher activation and migration reject malformed Device IDs before database writes", async () => {
  const activate=await handleTenantRoutes(
    new Request("https://worker.test/v2/vouchers/activate",{method:"POST",headers:{"Content-Type":"application/json","X-Device-ID":"bad"},body:JSON.stringify({username:"buyer",voucher_code:"XIAO-ABCD-EFGH",nonce:"nonce-value-123"})}),
    env(fakeDb()),
    cors,
    now,
  );
  const migrate=await handleTenantRoutes(
    new Request("https://worker.test/v2/vouchers/migrate",{method:"POST",headers:{"Content-Type":"application/json","X-Device-ID":"bad"},body:JSON.stringify({username:"buyer",migration_code:"XIAO-MIG-ABC",nonce:"nonce-value-456"})}),
    env(fakeDb()),
    cors,
    now,
  );
  assert.equal(activate.status,400);
  assert.equal(migrate.status,400);
});

test("Tenant package PUT deactivates omitted packages within a tenant-scoped batch", async () => {
  const batchCalls=[];
  const db=fakeDb({adminTenant:"seller_001",batchCalls});
  const response=await handleTenantRoutes(new Request("https://worker.test/v2/admin/tenants/seller_001/packages",{
    method:"PUT",headers:{"X-Admin-Proof":adminToken,"Content-Type":"application/json"},
    body:JSON.stringify({packages:[]}),
  }),env(db),cors,now);
  assert.equal(response.status,200);
  const body=await response.json();
  assert.equal(body.saved,0);
  assert.equal(batchCalls.length,1);
  assert.match(batchCalls[0][0].sql,/UPDATE voucher_packages SET is_active=0,updated_at_utc_ms=\?1 WHERE tenant_id=\?2/);
  assert.deepEqual(batchCalls[0][0].args,[now,"seller_001"]);
});

test("Device migration consumes its one-time code only after the tenant voucher rebind in the same batch", async () => {
  const batches=[];
  const db={
    prepare(sql) {
      return {bind(...args) {
        return {
          sql,args,
          async first() {
            if (sql.includes("FROM migration_codes m")) return {voucher_id:"voucher-1",tenant_id:"seller_001"};
            if (sql.includes("FROM vouchers WHERE tenant_id=?1 AND id=?2 AND username=?3")) {
              return {id:"voucher-1",username:"buyer",expires_at_utc_ms:now+86400000,is_banned:0,bound_device_hash:"d".repeat(64)};
            }
            return null;
          },
          async run() { return {meta:{changes:1}}; },
          async all() { return {results:[]}; },
        };
      }};
    },
    async batch(statements) {
        if (statements[0]?.sql?.includes("activation_rate_limits")) {
          return statements.map(() => ({meta:{changes:1}}));
        }
        batches.push(statements);
        return statements.map(() => ({meta:{changes:1}}));
      },
  };
  const response=await handleTenantRoutes(new Request("https://worker.test/v2/vouchers/migrate",{
    method:"POST",headers:{"Content-Type":"application/json","X-Device-ID":deviceHash},
    body:JSON.stringify({username:"buyer",migration_code:"XIAO-MIG-ONE-TIME",nonce:"nonce-value-789"}),
  }),env(db),cors,now);
  assert.equal(response.status,200);
  assert.equal(batches.length,1);
  assert.match(batches[0][0].sql,/UPDATE vouchers SET bound_device_hash/);
  assert.match(batches[0][1].sql,/UPDATE migration_codes SET used=1/);
  assert.match(batches[0][1].sql,/changes\(\)=1/);
  assert.match(batches[0][2].sql,/INSERT INTO sessions/);
  assert.match(batches[0][2].sql,/WHERE changes\(\)=1/);
  assert.match(batches[0][3].sql,/UPDATE sessions SET revoked=1/);
});

test("Multi-tenant voucher activation enforces username/IP abuse limits", async () => {
  const response=await handleTenantRoutes(new Request("https://worker.test/v2/vouchers/activate",{
    method:"POST",headers:{"Content-Type":"application/json","X-Device-ID":deviceHash,"CF-Connecting-IP":"203.0.113.10"},
    body:JSON.stringify({username:"buyer",voucher_code:"XIAO-ABCD-EFGH",nonce:"nonce-value-activation"}),
  }),env(fakeDb({activationAttempts:6})),cors,now);
  assert.equal(response.status,429);
  const body=await response.json();
  assert.equal(body.error,"activation_rate_limited");
});


function renewalDb({additionalVoucher = null, renewalReceipt = null, renewalChanges = [1,1,1,1], activeVoucherExpiry = now + 5 * 86400000} = {}) {
  const batches = [];
  const usedNonces = new Set();
  let renewalBatchRolledBack = false;
  let currentExpiry = activeVoucherExpiry;
  let storedVoucher = additionalVoucher ?? {
    id:"additional-voucher",
    created_at_utc_ms:now-1000,
    expires_at_utc_ms:now+30*86400000-1000,
    is_banned:0,
    bound_device_hash:null,
    activated_at_utc_ms:null,
  };
  let storedReceipt = renewalReceipt;
  const db = {
    prepare(sql) {
      return {
        bind(...args) {
          return {
            sql,
            args,
            async first() {
              if (sql.includes("FROM sessions s JOIN vouchers v")) {
                return {
                  tenantId:"seller_001",
                  voucherId:"active-voucher",
                  deviceHash,
                  sessionHash:"active-session-hash",
                  username:"buyer",
                };
              }
              if (sql.includes("FROM voucher_renewals r")) {
                // Emulate the old joined lookup returning the mutable voucher expiry;
                // the fixed receipt-only lookup must instead return the stored receipt.
                return sql.includes("JOIN vouchers v") && storedReceipt
                  ? {...storedReceipt,expires_at_utc_ms:currentExpiry}
                  : storedReceipt;
              }
              if (sql.includes("voucher_hash=?2") && sql.includes("id<>?4")) return storedVoucher;
              if (sql.includes("SELECT expires_at_utc_ms FROM vouchers")) {
                return {expires_at_utc_ms:currentExpiry};
              }
              return null;
            },
            async all() {
              if (sql.includes("FROM activation_rate_limits")) {
                return {results:args.map(key_hash=>({key_hash,window_started_at_utc_ms:now,attempt_count:1}))};
              }
              return {results:[]};
            },
            async run() {
              if (sql.includes("INSERT OR IGNORE INTO used_nonces")) {
                const nonce=args[0];
                if (usedNonces.has(nonce)) return {meta:{changes:0}};
                usedNonces.add(nonce);
              }
              return {meta:{changes:1}};
            },
          };
        },
      };
    },
    async batch(statements) {
      batches.push(statements);
      if (statements[0]?.sql.includes("activation_rate_limits")) {
        return statements.map(()=>({meta:{changes:1}}));
      }
      const results=statements.map((_,index)=>({meta:{changes:renewalChanges[index]??0}}));
      // Model the final NOT NULL commit guard: a failed conditional UPDATE makes
      // the receipt INSERT fail, and D1 batch rolls every preceding statement back.
      if (results.some(result=>(result.meta.changes??0)!==1)) {
        renewalBatchRolledBack = true;
        throw new Error("NOT NULL constraint failed: voucher_renewals.tenant_id");
      }
      storedVoucher = {...storedVoucher,bound_device_hash:statements[0].args[0],activated_at_utc_ms:statements[0].args[2]};
      currentExpiry = Math.max(currentExpiry, statements[1].args[5]) + statements[1].args[0];
      storedReceipt = {
        active_voucher_id:statements[3].args[2],
        device_hash:statements[3].args[3],
        extended_by_ms:statements[3].args[4],
        expires_at_utc_ms:currentExpiry,
      };
      return results;
    },
  };
  return {db,batches,usedNonces,get currentExpiry(){return currentExpiry;},get renewalBatchRolledBack(){return renewalBatchRolledBack;}};
}

test("Buyer package catalog serializes is_active as a JSON boolean", async () => {
  const response = await handleTenantRoutes(
    new Request("https://worker.test/v2/client/packages", {
      method: "GET",
      headers: { "Authorization": "Bearer " + buyerToken, "X-Device-ID": deviceHash },
    }),
    env(fakeDb({ buyerTenant: "seller_001" })),
    cors,
    now,
  );
  assert.equal(response.status, 200);
  const body = await response.json();
  assert.equal(body.packages.length, 1);
  assert.equal(body.packages[0].is_active, true);
  assert.equal(typeof body.packages[0].is_active, "boolean");
});

test("Voucher renewal consumes a different unused voucher and extends the current same-device session atomically", async () => {
  const state=renewalDb();
  const initialExpiry=state.currentExpiry;
  const response=await handleTenantRoutes(new Request("https://worker.test/v2/vouchers/renew",{
    method:"POST",
    headers:{
      "Content-Type":"application/json",
      "Authorization":"Bearer "+buyerToken,
      "X-Device-ID":deviceHash,
      "CF-Connecting-IP":"203.0.113.11",
    },
    body:JSON.stringify({voucher_code:"XIAO-NEW-CODE-1234",nonce:"renewal-nonce-123456"}),
  }),env(state.db),cors,now);

  assert.equal(response.status,200);
  const body=await response.json();
  assert.equal(body.renewed,true);
  assert.equal(body.tenant_id,"seller_001");
  assert.equal(body.expires_at_utc_ms,initialExpiry+30*86400000);
  assert.equal(body.extended_by_ms,30*86400000);
  assert.equal(body.consumed_voucher_hint,"1234");

  const renewalBatch=state.batches[1];
  assert.equal(renewalBatch.length,4);
  assert.match(renewalBatch[0].sql,/bound_device_hash=\?1/);
  assert.match(renewalBatch[0].sql,/activated_at_utc_ms=\?3/);
  assert.match(renewalBatch[0].sql,/s\.session_hash=\?8/);
  assert.deepEqual(renewalBatch[0].args.slice(0,4),[deviceHash,deviceHash.slice(0,4)+"…"+deviceHash.slice(-4),now,"seller_001"]);
  assert.ok(renewalBatch[1].sql.includes("changes()=1"));
  assert.ok(renewalBatch[2].sql.includes("changes()=1"));
  assert.match(renewalBatch[3].sql,/v\.expires_at_utc_ms/);
  assert.doesNotMatch(renewalBatch[3].sql,/CASE WHEN changes\(\)=1 THEN \?1 ELSE NULL END/);
  assert.equal(typeof body.expires_at_utc_ms,"number");
});

test("Voucher renewal after expiry starts the new duration at renewal time", async () => {
  const state=renewalDb({activeVoucherExpiry:now-10*86400000});
  const response=await handleTenantRoutes(new Request("https://worker.test/v2/vouchers/renew",{
    method:"POST",
    headers:{"Content-Type":"application/json","Authorization":"Bearer "+buyerToken,"X-Device-ID":deviceHash},
    body:JSON.stringify({voucher_code:"XIAO-NEW-CODE-1234",nonce:"renewal-nonce-after-expiry"}),
  }),env(state.db),cors,now);
  assert.equal(response.status,200);
  const body=await response.json();
  assert.equal(body.renewed,true);
  assert.equal(body.expires_at_utc_ms,now+30*86400000);
  const renewalBatch=state.batches[1];
  assert.match(renewalBatch[1].sql,/MAX\(expires_at_utc_ms,\?6\)\+\?1/);
  assert.doesNotMatch(renewalBatch[2].sql,/expires_at_utc_ms>\?5/);
});
test("Voucher renewal rejects an already activated or device-bound additional code", async () => {
  const state=renewalDb({
    additionalVoucher:{
      id:"additional-voucher",
      created_at_utc_ms:now-1000,
      expires_at_utc_ms:now+30*86400000-1000,
      is_banned:0,
      bound_device_hash:"d".repeat(64),
      activated_at_utc_ms:now-500,
    },
  });
  const response=await handleTenantRoutes(new Request("https://worker.test/v2/vouchers/renew",{
    method:"POST",
    headers:{"Content-Type":"application/json","Authorization":"Bearer "+buyerToken,"X-Device-ID":deviceHash},
    body:JSON.stringify({voucher_code:"XIAO-USED-CODE-1234",nonce:"renewal-nonce-used-123"}),
  }),env(state.db),cors,now);

  assert.equal(response.status,403);
  assert.equal(state.batches.filter(batch=>batch.length===4).length,0);
});

test("Voucher renewal retry returns the receipt for the same active voucher/device without extending twice", async () => {
  const state=renewalDb({
    additionalVoucher:{
      id:"additional-voucher",
      created_at_utc_ms:now-1000,
      expires_at_utc_ms:now+30*86400000-1000,
      is_banned:0,
      bound_device_hash:deviceHash,
      activated_at_utc_ms:now-500,
    },
    renewalReceipt:{
      active_voucher_id:"active-voucher",
      device_hash:deviceHash,
      extended_by_ms:30*86400000,
      expires_at_utc_ms:now+35*86400000,
    },
  });
  const response=await handleTenantRoutes(new Request("https://worker.test/v2/vouchers/renew",{
    method:"POST",
    headers:{"Content-Type":"application/json","Authorization":"Bearer "+buyerToken,"X-Device-ID":deviceHash},
    body:JSON.stringify({voucher_code:"XIAO-NEW-CODE-1234",nonce:"renewal-nonce-retry-123"}),
  }),env(state.db),cors,now);

  assert.equal(response.status,200);
  const body=await response.json();
  assert.equal(body.renewed,true);
  assert.equal(body.replayed,true);
  assert.equal(body.extended_by_ms,30*86400000);
  assert.equal(body.expires_at_utc_ms,now+35*86400000);
  assert.equal(state.batches.filter(batch=>batch.length===4).length,0);
});

test("Voucher renewal replay returns the immutable receipt expiry, not a later active-voucher expiry", async () => {
  const receiptExpiry=now+35*86400000;
  const state=renewalDb({
    activeVoucherExpiry:now+90*86400000,
    additionalVoucher:{
      id:"additional-voucher",
      created_at_utc_ms:now-1000,
      expires_at_utc_ms:now-1,
      is_banned:0,
      bound_device_hash:deviceHash,
      activated_at_utc_ms:now-500,
    },
    renewalReceipt:{
      active_voucher_id:"active-voucher",
      device_hash:deviceHash,
      extended_by_ms:30*86400000,
      expires_at_utc_ms:receiptExpiry,
    },
  });
  const response=await handleTenantRoutes(new Request("https://worker.test/v2/vouchers/renew",{
    method:"POST",
    headers:{"Content-Type":"application/json","Authorization":"Bearer "+buyerToken,"X-Device-ID":deviceHash},
    body:JSON.stringify({voucher_code:"XIAO-NEW-CODE-1234",nonce:"renewal-nonce-receipt-expiry"}),
  }),env(state.db),cors,now);

  assert.equal(response.status,200);
  const body=await response.json();
  assert.equal(body.replayed,true);
  assert.equal(body.expires_at_utc_ms,receiptExpiry);
  assert.notEqual(body.expires_at_utc_ms,state.currentExpiry);
  assert.equal(state.batches.filter(batch=>batch.length===4).length,0);
});

test("Voucher renewal replay succeeds after the consumed voucher has expired", async () => {
  const receiptExpiry=now+35*86400000;
  const state=renewalDb({
    additionalVoucher:{
      id:"additional-voucher",
      created_at_utc_ms:now-30*86400000,
      expires_at_utc_ms:now-1,
      is_banned:0,
      bound_device_hash:deviceHash,
      activated_at_utc_ms:now-29*86400000,
    },
    renewalReceipt:{
      active_voucher_id:"active-voucher",
      device_hash:deviceHash,
      extended_by_ms:30*86400000,
      expires_at_utc_ms:receiptExpiry,
    },
  });
  const response=await handleTenantRoutes(new Request("https://worker.test/v2/vouchers/renew",{
    method:"POST",
    headers:{"Content-Type":"application/json","Authorization":"Bearer "+buyerToken,"X-Device-ID":deviceHash},
    body:JSON.stringify({voucher_code:"XIAO-EXPIRED-CODE-1234",nonce:"renewal-nonce-expired-receipt"}),
  }),env(state.db),cors,now);

  assert.equal(response.status,200);
  const body=await response.json();
  assert.equal(body.replayed,true);
  assert.equal(body.expires_at_utc_ms,receiptExpiry);
  assert.equal(state.batches.filter(batch=>batch.length===4).length,0);
});

test("Voucher renewal retry after a lost HTTP response reuses the same nonce and receipt", async () => {
  const state=renewalDb();
  const request=()=>new Request("https://worker.test/v2/vouchers/renew",{
    method:"POST",
    headers:{"Content-Type":"application/json","Authorization":"Bearer "+buyerToken,"X-Device-ID":deviceHash},
    body:JSON.stringify({voucher_code:"XIAO-NEW-CODE-1234",nonce:"same-renewal-nonce-123"}),
  });

  // The first request commits the consume/extend/session/receipt batch, but assume
  // its HTTP response is lost before the client can observe it.
  const first=await handleTenantRoutes(request(),env(state.db),cors,now);
  assert.equal(first.status,200);
  const firstBody=await first.json();
  assert.equal(firstBody.replayed,false);
  assert.equal(state.batches.filter(batch=>batch.length===4).length,1);
  const committedExpiry=state.currentExpiry;

  // The client retries the exact request, including the already-used nonce.
  const retry=await handleTenantRoutes(request(),env(state.db),cors,now);
  assert.equal(retry.status,200);
  const retryBody=await retry.json();
  assert.equal(retryBody.replayed,true);
  assert.equal(retryBody.expires_at_utc_ms,committedExpiry);
  assert.equal(retryBody.extended_by_ms,30*86400000);
  assert.equal(state.currentExpiry,committedExpiry);
  assert.equal(state.batches.filter(batch=>batch.length===4).length,1);
  assert.equal(state.usedNonces.has("same-renewal-nonce-123"),true);
});

test("Voucher renewal rolls back the whole batch when any guarded UPDATE is a no-op", async () => {
  for (const renewalChanges of [[0,0,0,0],[1,0,0,0],[1,1,0,0]]) {
    const state=renewalDb({renewalChanges});
    const response=await handleTenantRoutes(new Request("https://worker.test/v2/vouchers/renew",{
      method:"POST",
      headers:{"Content-Type":"application/json","Authorization":"Bearer "+buyerToken,"X-Device-ID":deviceHash},
      body:JSON.stringify({voucher_code:"XIAO-NEW-CODE-1234",nonce:"renewal-nonce-race-123"}),
    }),env(state.db),cors,now);

    assert.equal(response.status,503);
    assert.equal(state.renewalBatchRolledBack,true);
    const renewalBatch=state.batches[1];
    assert.equal(renewalBatch.length,4);
    assert.ok(renewalBatch[1].sql.includes("changes()=1"));
    assert.ok(renewalBatch[2].sql.includes("changes()=1"));
    assert.match(renewalBatch[3].sql,/v\.expires_at_utc_ms/);
  }
});


test("Tenant admin session cannot authorize platform endpoints", async () => {
  const response = await handleTenantRoutes(
    new Request("https://worker.test/v2/platform/tenants", {
      headers: { "X-Admin-Proof": adminToken },
    }),
    env(fakeDb({ adminTenant: "seller_001" })),
    cors,
    now,
  );
  assert.equal(response.status, 401);
  assert.deepEqual(await response.json(), { error: "platform_admin_required" });
});

test("Platform tenant creation rejects non-string payload fields", async () => {
  const sqlSeen = [];
  const db = {
    prepare(sql) {
      sqlSeen.push(sql);
      return {
        bind() {
          return {
            async first() {
              if (sql.includes("tenant_id IS NULL AND admin_id IS NULL") || sql.includes("FROM admin_sessions WHERE token_hash=?1")) {
                return { expires_at_utc_ms: now + 60_000, revoked: 0 };
              }
              return null;
            },
            async run() { return { meta: { changes: 1 } }; },
            async all() { return { results: [] }; },
          };
        },
      };
    },
    async batch() { return []; },
  };
  const response = await handleTenantRoutes(
    new Request("https://worker.test/v2/platform/tenants", {
      method: "POST",
      headers: { "Content-Type": "application/json", "X-Admin-Proof": adminToken },
      body: JSON.stringify({ slug: 42, display_name: "Invalid Tenant" }),
    }),
    env(db),
    cors,
    now,
  );
  assert.equal(response.status, 400);
  assert.deepEqual(await response.json(), { error: "invalid_tenant" });
});

test("Tenant model sync rejects string booleans instead of persisting truthy flags", async () => {
  const batches = [];
  const response = await handleTenantRoutes(
    new Request("https://worker.test/v2/admin/tenants/seller_001/models", {
      method: "PUT",
      headers: { "Content-Type": "application/json", "X-Admin-Proof": adminToken },
      body: JSON.stringify({
        models: [{
          public_model_id: "model-one",
          provider_id: "provider-one",
          upstream_model_id: "upstream-one",
          display_name: "Model One",
          is_default: "true",
        }],
      }),
    }),
    env(fakeDb({ adminTenant: "seller_001", batchCalls: batches })),
    cors,
    now,
  );
  assert.equal(response.status, 400);
  assert.deepEqual(await response.json(), { error: "invalid_model_flags" });
  assert.equal(batches.length, 0);
});


test("Tenant admin challenge rate limit is scoped to source IP, not username", async () => {
  const rateLimitState = new Map();
  const db = fakeDb({ rateLimitState });
  const sendChallenge = (ip, username) => handleTenantRoutes(
    new Request("https://worker.test/v2/admin/auth/challenge", {
      method: "POST",
      headers: { "Content-Type": "application/json", "CF-Connecting-IP": ip },
      body: JSON.stringify({ tenant_id: "seller_001", username }),
    }),
    env(db),
    cors,
    now,
  );

  // Different usernames from one source IP share one counter.
  assert.equal((await sendChallenge("203.0.113.51", "admin-one")).status, 200);
  assert.equal((await sendChallenge("203.0.113.51", "admin-two")).status, 200);
  assert.equal(rateLimitState.size, 1);
  assert.equal([...rateLimitState.values()][0].attempt_count, 2);

  // The same username from another source IP gets an independent counter.
  assert.equal((await sendChallenge("203.0.113.52", "admin-one")).status, 200);
  assert.equal(rateLimitState.size, 2);
  assert.deepEqual([...rateLimitState.values()].map(row => row.attempt_count), [2, 1]);
});

test("Tenant admin challenge blocks the same source IP across different usernames at the IP limit", async () => {
  const rateLimitState = new Map();
  const db = fakeDb({ rateLimitState });
  const sendChallenge = (username) => handleTenantRoutes(
    new Request("https://worker.test/v2/admin/auth/challenge", {
      method: "POST",
      headers: { "Content-Type": "application/json", "CF-Connecting-IP": "203.0.113.53" },
      body: JSON.stringify({ tenant_id: "seller_001", username }),
    }),
    env(db),
    cors,
    now,
  );

  let response;
  for (let attempt = 0; attempt < 20; attempt += 1) {
    response = await sendChallenge(attempt % 2 === 0 ? "admin-one" : "admin-two");
    assert.equal(response.status, 200, `attempt ${attempt + 1} should be allowed`);
  }
  response = await sendChallenge("admin-three");
  assert.equal(response.status, 429);
  assert.equal((await response.json()).error, "admin_auth_rate_limited");
  assert.equal(rateLimitState.size, 1);
  assert.equal([...rateLimitState.values()][0].attempt_count, 21);
});

test("Tenant admin challenge endpoint enforces the per-IP attempt limit", async () => {
  const response = await handleTenantRoutes(
    new Request("https://worker.test/v2/admin/auth/challenge", {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "CF-Connecting-IP": "203.0.113.50",
      },
      body: JSON.stringify({ tenant_id: "seller_001", username: "admin-one" }),
    }),
    env(fakeDb({ activationAttempts: 21 })),
    cors,
    now,
  );
  assert.equal(response.status, 429);
  assert.equal((await response.json()).error, "admin_auth_rate_limited");
});


test("Voucher activation rejects non-string credentials without throwing", async () => {
  const response = await handleTenantRoutes(
    new Request("https://worker.test/v2/vouchers/activate", {
      method: "POST",
      headers: { "Content-Type": "application/json", "X-Device-ID": deviceHash },
      body: JSON.stringify({ username: 123, voucher_code: "XIAO-ABCD-EFGH", nonce: "nonce-value-123" }),
    }),
    env(fakeDb()),
    cors,
    now,
  );
  assert.equal(response.status, 400);
  assert.deepEqual(await response.json(), { error: "invalid_payload" });
});

test("Package sync rejects numeric strings and non-boolean active flags", async () => {
  const batches = [];
  const response = await handleTenantRoutes(
    new Request("https://worker.test/v2/admin/tenants/seller_001/packages", {
      method: "PUT",
      headers: { "Content-Type": "application/json", "X-Admin-Proof": adminToken },
      body: JSON.stringify({
        packages: [{
          id: "pkg-one",
          name: "Package One",
          duration_days: "30",
          price_idr: 10000,
          is_active: "true",
        }],
      }),
    }),
    env(fakeDb({ adminTenant: "seller_001", batchCalls: batches })),
    cors,
    now,
  );
  assert.equal(response.status, 400);
  assert.deepEqual(await response.json(), { error: "invalid_package" });
  assert.equal(batches.length, 0);
});

test("Provisioning refuses to silently reuse a disabled admin identity", async () => {
  const db = {
    prepare(sql) {
      return {
        bind(...args) {
          return {
            async first() {
              if (sql.includes("tenant_id IS NULL AND admin_id IS NULL") || sql.includes("FROM admin_sessions WHERE token_hash=?1")) {
                return { expires_at_utc_ms: now + 60_000, revoked: 0 };
              }
              if (sql.includes("FROM tenants WHERE tenant_id=?1")) return { tenant_id: "seller_001" };
              if (sql.includes("FROM admin_identities WHERE username=?1")) {
                return { admin_id: "disabled-admin", status: "disabled" };
              }
              return null;
            },
            async run() { return { meta: { changes: 1 } }; },
            async all() { return { results: [] }; },
          };
        },
      };
    },
    async batch() { throw new Error("batch must not run for disabled identity"); },
  };
  const response = await handleTenantRoutes(
    new Request("https://worker.test/v2/platform/tenants/seller_001/admins", {
      method: "POST",
      headers: { "Content-Type": "application/json", "X-Admin-Proof": adminToken },
      body: JSON.stringify({ username: "admin-one", role: "admin" }),
    }),
    env(db),
    cors,
    now,
  );
  assert.equal(response.status, 409);
  assert.deepEqual(await response.json(), { error: "admin_identity_disabled" });
});


test("Admin verify accepts generated UUID challenge identifiers", async () => {
  const response = await handleTenantRoutes(
    new Request("https://worker.test/v2/admin/auth/verify", {
      method: "POST",
      headers: { "Content-Type": "application/json", "CF-Connecting-IP": "203.0.113.51" },
      body: JSON.stringify({
        challenge_id: "123e4567-e89b-42d3-a456-426614174000",
        challenge_hex: "a".repeat(64),
        nonce: "b".repeat(32),
        hmac_tag_hex: "c".repeat(64),
      }),
    }),
    env(fakeDb()),
    cors,
    now,
  );
  assert.equal(response.status, 403);
  assert.deepEqual(await response.json(), { error: "challenge_invalid" });
});
