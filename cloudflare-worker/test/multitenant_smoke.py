#!/usr/bin/env python3
"""Offline SQLite/D1-compatible multi-tenant migration and isolation smoke tests."""
from pathlib import Path
import sqlite3

ROOT = Path(__file__).resolve().parents[1]
SCHEMA = ROOT / "schema.sql"
MIGRATION = ROOT / "migrations" / "0003_multi_tenant.sql"
BUYER_MIGRATION = ROOT / "migrations" / "0004_tenant_buyers.sql"
HARDENING_MIGRATION = ROOT / "migrations" / "0005_tenant_immutability_and_package_safety.sql"
PACKAGE_KEY_MIGRATION = ROOT / "migrations" / "0006_tenant_scoped_package_ids.sql"
INTEGRITY_MIGRATION = ROOT / "migrations" / "0007_tenant_integrity_and_idempotency.sql"
MODEL_FALLBACK_MIGRATION = ROOT / "migrations" / "0008_tenant_model_fallback.sql"
RENEWAL_MIGRATION = ROOT / "migrations" / "0009_voucher_renewal_receipts.sql"
RENEWAL_IMMUTABILITY_MIGRATION = ROOT / "migrations" / "0010_runtime_indexes_and_renewal_immutability.sql"


def expect_integrity_error(db: sqlite3.Connection, sql: str, args: tuple) -> None:
    try:
        db.execute(sql, args)
    except sqlite3.IntegrityError:
        return
    raise AssertionError("Expected tenant isolation constraint to reject cross-tenant row")


def verify_renewal_batch_atomicity() -> None:
    """Exercise the renewal SQL guard with real SQLite transaction rollback semantics."""
    def run_case(fail_stage: str | None = None) -> tuple[bool, tuple, tuple, int, tuple, tuple, int | None]:
        conn = sqlite3.connect(":memory:", isolation_level=None)
        conn.executescript(
            """
            CREATE TABLE vouchers (
                tenant_id TEXT NOT NULL, id TEXT NOT NULL, username TEXT NOT NULL,
                voucher_hash TEXT NOT NULL, bound_device_hash TEXT,
                is_banned INTEGER NOT NULL, expires_at_utc_ms INTEGER NOT NULL,
                PRIMARY KEY (tenant_id, id)
            );
            CREATE TABLE sessions (
                session_hash TEXT PRIMARY KEY, tenant_id TEXT NOT NULL, voucher_id TEXT NOT NULL,
                device_hash TEXT NOT NULL, revoked INTEGER NOT NULL, expires_at_utc_ms INTEGER NOT NULL
            );
            CREATE TABLE voucher_renewals (
                tenant_id TEXT NOT NULL, consumed_voucher_id TEXT NOT NULL, active_voucher_id TEXT NOT NULL,
                device_hash TEXT NOT NULL, extended_by_ms INTEGER NOT NULL,
                expires_at_utc_ms INTEGER NOT NULL, created_at_utc_ms INTEGER NOT NULL,
                PRIMARY KEY (tenant_id, consumed_voucher_id)
            );
            INSERT INTO vouchers VALUES ('tenant-a','active','buyer','active-hash','device-a',0,5000);
            INSERT INTO vouchers VALUES ('tenant-a','extra','buyer','extra-hash',NULL,0,9000);
            INSERT INTO sessions VALUES ('session-a','tenant-a','active','device-a',0,5000);
            """
        )
        if fail_stage == "consume":
            conn.execute("UPDATE vouchers SET bound_device_hash='other-device' WHERE id='extra'")
        elif fail_stage == "extend":
            conn.executescript(
                """
                CREATE TRIGGER force_extend_noop AFTER UPDATE OF bound_device_hash ON vouchers
                WHEN NEW.id='extra'
                BEGIN
                    UPDATE vouchers SET is_banned=1 WHERE id='active';
                END;
                """
            )
        elif fail_stage == "session":
            conn.executescript(
                """
                CREATE TRIGGER force_session_noop AFTER UPDATE OF expires_at_utc_ms ON vouchers
                WHEN NEW.id='active'
                BEGIN
                    UPDATE sessions SET revoked=1 WHERE session_hash='session-a';
                END;
                """
            )

        before_vouchers = tuple(conn.execute(
            "SELECT id,bound_device_hash,is_banned,expires_at_utc_ms FROM vouchers ORDER BY id"
        ).fetchall())
        before_session = tuple(conn.execute(
            "SELECT session_hash,revoked,expires_at_utc_ms FROM sessions"
        ).fetchall())
        rolled_back = False
        conn.execute("BEGIN")
        try:
            conn.execute(
                """UPDATE vouchers
                   SET bound_device_hash='device-a'
                   WHERE tenant_id='tenant-a' AND id='extra' AND username='buyer'
                     AND bound_device_hash IS NULL AND is_banned=0"""
            )
            conn.execute(
                """UPDATE vouchers SET expires_at_utc_ms=expires_at_utc_ms+3000
                   WHERE tenant_id='tenant-a' AND id='active' AND username='buyer'
                     AND bound_device_hash='device-a' AND is_banned=0
                     AND expires_at_utc_ms>1000 AND changes()=1"""
            )
            conn.execute(
                """UPDATE sessions
                   SET expires_at_utc_ms=(
                       SELECT expires_at_utc_ms FROM vouchers
                       WHERE tenant_id='tenant-a' AND id='active' AND is_banned=0
                   )
                   WHERE session_hash='session-a' AND tenant_id='tenant-a'
                     AND voucher_id='active' AND device_hash='device-a'
                     AND revoked=0 AND expires_at_utc_ms>1000 AND changes()=1"""
            )
            conn.execute(
                """INSERT INTO voucher_renewals
                   (tenant_id,consumed_voucher_id,active_voucher_id,device_hash,
                    extended_by_ms,expires_at_utc_ms,created_at_utc_ms)
                   SELECT 'tenant-a','extra','active','device-a',3000,
                          CASE WHEN changes()=1 THEN v.expires_at_utc_ms ELSE NULL END,1000
                   FROM vouchers v
                   WHERE v.tenant_id='tenant-a' AND v.id='active'
                     AND v.bound_device_hash='device-a' AND v.is_banned=0
                     AND changes()=1"""
            )
            conn.execute("COMMIT")
        except sqlite3.IntegrityError:
            conn.execute("ROLLBACK")
            rolled_back = True

        after_vouchers = tuple(conn.execute(
            "SELECT id,bound_device_hash,is_banned,expires_at_utc_ms FROM vouchers ORDER BY id"
        ).fetchall())
        after_session = tuple(conn.execute(
            "SELECT session_hash,revoked,expires_at_utc_ms FROM sessions"
        ).fetchall())
        receipt_count = conn.execute("SELECT count(*) FROM voucher_renewals").fetchone()[0]
        receipt_expiry = conn.execute("SELECT expires_at_utc_ms FROM voucher_renewals").fetchone()[0] if receipt_count else None
        conn.close()
        return rolled_back, before_vouchers, after_vouchers, receipt_count, before_session, after_session, receipt_expiry

    success = run_case()
    assert success[0] is False
    assert success[2][0][3] == 8000
    assert success[2][1][1] == "device-a"
    assert success[3] == 1
    assert success[5][0][2] == 8000
    assert success[6] == 8000

    for fail_stage in ("consume", "extend", "session"):
        result = run_case(fail_stage)
        assert result[0] is True, f"expected SQL guard to abort {fail_stage} failure"
        assert result[1] == result[2], f"voucher rows partially changed after {fail_stage} failure"
        assert result[3] == 0, f"receipt unexpectedly persisted after {fail_stage} failure"
        assert result[4] == result[5], f"session row partially changed after {fail_stage} failure"


def run() -> None:
    db = sqlite3.connect(":memory:", isolation_level=None)
    db.execute("PRAGMA foreign_keys=ON")
    db.executescript(SCHEMA.read_text(encoding="utf-8"))

    # Simulate existing production-shaped legacy records before the additive migration.
    now = 1_800_000_000_000
    db.execute(
        "INSERT INTO voucher_packages(id,name,duration_days,price_idr,is_active) VALUES('legacy-pkg','Legacy',30,10000,1)"
    )
    db.execute(
        """INSERT INTO vouchers
        (id,username,voucher_hash,bound_device_hash,device_fingerprint_short,expires_at_utc_ms,is_banned,created_at_utc_ms,activated_at_utc_ms,package_id)
        VALUES('legacy-voucher','legacy-user','legacy-hash','old-device','oldfp',?,0,?,?, 'legacy-pkg')""",
        (now + 30 * 86_400_000, now, now - 1000),
    )
    db.execute(
        """INSERT INTO sessions
        (session_hash,voucher_id,device_hash,expires_at_utc_ms,revoked,created_at_utc_ms)
        VALUES('legacy-session','legacy-voucher','old-device',?,0,?)""",
        (now + 30 * 86_400_000, now),
    )
    db.execute(
        """INSERT INTO voucher_idempotency
        (idempotency_key,request_hash,status,voucher_id,voucher_hint,package_id,response_status,encrypted_response,created_at_utc_ms,ciphertext_expires_at_utc_ms)
        VALUES('legacy-idem','legacy-request','completed','legacy-voucher','hint','legacy-pkg',201,'encrypted',?,?)""",
        (now, now + 900_000),
    )
    db.executescript(MIGRATION.read_text(encoding="utf-8"))
    db.executescript(BUYER_MIGRATION.read_text(encoding="utf-8"))
    db.executescript(HARDENING_MIGRATION.read_text(encoding="utf-8"))
    db.executescript(PACKAGE_KEY_MIGRATION.read_text(encoding="utf-8"))
    db.executescript(INTEGRITY_MIGRATION.read_text(encoding="utf-8"))
    db.executescript(MODEL_FALLBACK_MIGRATION.read_text(encoding="utf-8"))
    db.executescript(RENEWAL_MIGRATION.read_text(encoding="utf-8"))
    db.executescript(RENEWAL_IMMUTABILITY_MIGRATION.read_text(encoding="utf-8"))

    # Legacy data is mapped to the first seller without changing its identifiers or expiry.
    assert db.execute("SELECT tenant_id FROM vouchers WHERE id='legacy-voucher'").fetchone()[0] == "seller_001"
    assert db.execute("SELECT tenant_id FROM sessions WHERE session_hash='legacy-session'").fetchone()[0] == "seller_001"
    assert db.execute("SELECT tenant_id FROM voucher_packages WHERE id='legacy-pkg'").fetchone()[0] == "seller_001"
    assert db.execute("SELECT buyer_id FROM vouchers WHERE id='legacy-voucher'").fetchone()[0] == "legacy-user"
    assert db.execute("SELECT username FROM buyer_accounts WHERE tenant_id='seller_001' AND buyer_id='legacy-user'").fetchone()[0] == "legacy-user"
    assert db.execute("SELECT expires_at_utc_ms FROM vouchers WHERE id='legacy-voucher'").fetchone()[0] == now + 30 * 86_400_000

    # Tenant ownership cannot be rewritten after the initial migration backfill.
    expect_integrity_error(db, "UPDATE vouchers SET tenant_id='seller_002' WHERE id='legacy-voucher'", ())
    expect_integrity_error(db, "UPDATE sessions SET tenant_id='seller_002' WHERE session_hash='legacy-session'", ())
    expect_integrity_error(db, "UPDATE voucher_packages SET tenant_id='seller_002' WHERE id='legacy-pkg'", ())
    # Historical package rows remain protected while referenced; deactivation is safe.
    expect_integrity_error(db, "DELETE FROM voucher_packages WHERE id='legacy-pkg'", ())
    db.execute("UPDATE voucher_packages SET is_active=0 WHERE tenant_id='seller_001' AND id='legacy-pkg'")
    assert db.execute("SELECT is_active FROM voucher_packages WHERE id='legacy-pkg'").fetchone()[0] == 0

    db.execute(
        "INSERT INTO tenants(tenant_id,slug,display_name,status,created_at_utc_ms,updated_at_utc_ms) VALUES('seller_002','seller-two','Seller Two','active',?,?)",
        (now, now),
    )
    db.execute(
        "INSERT INTO voucher_packages(id,tenant_id,name,duration_days,price_idr,is_active) VALUES('seller2-pkg','seller_002','Seller 2',7,5000,1)"
    )
    db.execute(
        """INSERT INTO vouchers(id,tenant_id,username,voucher_hash,expires_at_utc_ms,is_banned,created_at_utc_ms,package_id)
           VALUES('seller2-voucher','seller_002','buyer-two','seller2-hash',?,0,?,'seller2-pkg')""",
        (now + 7 * 86_400_000, now),
    )
    assert db.execute("SELECT buyer_id FROM vouchers WHERE id='seller2-voucher'").fetchone()[0] == "buyer-two"
    assert db.execute("SELECT count(*) FROM buyer_accounts WHERE tenant_id='seller_002' AND username='buyer-two'").fetchone()[0] == 1

    # Package IDs are scoped to a tenant: different sellers can both define "basic".
    db.execute("INSERT INTO voucher_packages(id,tenant_id,name,duration_days,price_idr,is_active) VALUES('basic','seller_001','A Basic',30,10000,1)")
    db.execute("INSERT INTO voucher_packages(id,tenant_id,name,duration_days,price_idr,is_active) VALUES('basic','seller_002','B Basic',7,5000,1)")
    assert db.execute("SELECT count(*) FROM voucher_packages WHERE id='basic'").fetchone()[0] == 2

    # Idempotency keys are unique within a tenant, not globally.
    db.execute(
        """INSERT INTO voucher_idempotency
           (idempotency_key,tenant_id,request_hash,status,voucher_id,voucher_hint,package_id,response_status,created_at_utc_ms,ciphertext_expires_at_utc_ms)
           VALUES('shared-key','seller_001','request-a','completed','legacy-voucher','hint-a','basic',201,?,?)""",
        (now, now + 900000),
    )
    db.execute(
        """INSERT INTO voucher_idempotency
           (idempotency_key,tenant_id,request_hash,status,voucher_id,voucher_hint,package_id,response_status,created_at_utc_ms,ciphertext_expires_at_utc_ms)
           VALUES('shared-key','seller_002','request-b','completed','seller2-voucher','hint-b','basic',201,?,?)""",
        (now, now + 900000),
    )
    assert db.execute("SELECT count(*) FROM voucher_idempotency WHERE idempotency_key='shared-key'").fetchone()[0] == 2

    # Cross-tenant voucher references and invalid Seller Admin sessions are rejected.
    expect_integrity_error(
        db,
        """INSERT INTO voucher_idempotency
           (idempotency_key,tenant_id,request_hash,status,voucher_id,voucher_hint,package_id,response_status,created_at_utc_ms,ciphertext_expires_at_utc_ms)
           VALUES('bad-voucher-ref','seller_002','h','completed','legacy-voucher','hint','seller2-pkg',201,?,?)""",
        (now, now + 900000),
    )
    expect_integrity_error(
        db,
        "INSERT INTO audit_logs(id,tenant_id,event_type,actor_fingerprint,detail,created_at_utc_ms) VALUES('bad-audit','unknown-tenant','TEST','admin','x',?)",
        (now,),
    )
    expect_integrity_error(db, "DELETE FROM tenants WHERE tenant_id='seller_002'", ())
    db.execute(
        """INSERT INTO vouchers(id,tenant_id,username,buyer_id,voucher_hash,expires_at_utc_ms,is_banned,created_at_utc_ms,package_id)
           VALUES('basic-voucher-a','seller_001','legacy-user','legacy-user','basic-hash-a',?,0,?,'basic')""",
        (now + 30 * 86_400_000, now),
    )
    db.execute(
        """INSERT INTO vouchers(id,tenant_id,username,buyer_id,voucher_hash,expires_at_utc_ms,is_banned,created_at_utc_ms,package_id)
           VALUES('basic-voucher-b','seller_002','buyer-two','buyer-two','basic-hash-b',?,0,?,'basic')""",
        (now + 7 * 86_400_000, now),
    )

    # A voucher cannot be attached to a buyer identity owned by another seller.
    expect_integrity_error(
        db,
        """INSERT INTO vouchers(id,tenant_id,username,buyer_id,voucher_hash,expires_at_utc_ms,is_banned,created_at_utc_ms,package_id)
           VALUES('cross-buyer-voucher','seller_002','buyer-two','legacy-user','cross-buyer-hash',?,0,?,'seller2-pkg')""",
        (now + 100000, now),
    )
    expect_integrity_error(
        db,
        "UPDATE vouchers SET buyer_id='legacy-user' WHERE tenant_id='seller_002' AND id='seller2-voucher'",
        (),
    )

    # Cross-tenant package reference must be rejected even though both rows exist.
    expect_integrity_error(
        db,
        """INSERT INTO vouchers(id,tenant_id,username,voucher_hash,expires_at_utc_ms,is_banned,created_at_utc_ms,package_id)
           VALUES('cross-voucher','seller_002','u2','cross-hash',?,0,?,'legacy-pkg')""",
        (now + 100000, now),
    )
    # Cross-tenant session-to-voucher reference must be rejected.
    expect_integrity_error(
        db,
        """INSERT INTO sessions(session_hash,tenant_id,voucher_id,device_hash,expires_at_utc_ms,revoked,created_at_utc_ms)
           VALUES('cross-session','seller_002','legacy-voucher',?, ?,0,?)""",
        ("b" * 64, now + 100000, now),
    )
    # Idempotency records cannot refer to another seller's package.
    expect_integrity_error(
        db,
        """INSERT INTO voucher_idempotency
           (idempotency_key,tenant_id,request_hash,status,voucher_id,voucher_hint,package_id,response_status,created_at_utc_ms,ciphertext_expires_at_utc_ms)
           VALUES('cross-idem','seller_002','h','completed','v','hint','legacy-pkg',201,?,?)""",
        (now, now + 900000),
    )

    # Provider/model composite FK blocks a model from pointing at another tenant's provider.
    db.execute(
        """INSERT INTO tenant_providers
        (provider_id,tenant_id,provider_name,base_url,token_ciphertext,token_nonce,token_tag,key_version,metadata_json,status,created_at_utc_ms,updated_at_utc_ms)
        VALUES('provider-1','seller_001','ZephRouter','https://api.zephrouter.com/v1','cipher','nonce','tag',1,'{}','active',?,?)""",
        (now, now),
    )
    expect_integrity_error(
        db,
        """INSERT INTO tenant_models
        (tenant_id,public_model_id,provider_id,upstream_model_id,display_name,is_default,is_active,sort_order,created_at_utc_ms,updated_at_utc_ms)
        VALUES('seller_002','public-model','provider-1','upstream','Model',0,1,0,?,?)""",
        (now, now),
    )

    # One default and one explicitly configured fallback may exist per tenant.
    # A fallback must be active and cannot also be the default model.
    db.execute(
        """INSERT INTO tenant_models
        (tenant_id,public_model_id,provider_id,upstream_model_id,display_name,is_default,is_fallback,is_active,sort_order,created_at_utc_ms,updated_at_utc_ms)
        VALUES('seller_001','model-default','provider-1','up-default','Default Model',1,0,1,0,?,?)""",
        (now, now),
    )
    db.execute(
        """INSERT INTO tenant_models
        (tenant_id,public_model_id,provider_id,upstream_model_id,display_name,is_default,is_fallback,is_active,sort_order,created_at_utc_ms,updated_at_utc_ms)
        VALUES('seller_001','model-fallback','provider-1','up-fallback','Fallback Model',0,1,1,1,?,?)""",
        (now, now),
    )
    expect_integrity_error(
        db,
        """INSERT INTO tenant_models
        (tenant_id,public_model_id,provider_id,upstream_model_id,display_name,is_default,is_fallback,is_active,sort_order,created_at_utc_ms,updated_at_utc_ms)
        VALUES('seller_001','model-fallback-duplicate','provider-1','up-other','Other Fallback',0,1,1,2,?,?)""",
        (now, now),
    )
    expect_integrity_error(
        db,
        """INSERT INTO tenant_models
        (tenant_id,public_model_id,provider_id,upstream_model_id,display_name,is_default,is_fallback,is_active,sort_order,created_at_utc_ms,updated_at_utc_ms)
        VALUES('seller_001','model-default-duplicate','provider-1','up-other-default','Other Default',1,0,1,2,?,?)""",
        (now, now),
    )
    expect_integrity_error(
        db,
        """INSERT INTO tenant_models
        (tenant_id,public_model_id,provider_id,upstream_model_id,display_name,is_default,is_fallback,is_active,sort_order,created_at_utc_ms,updated_at_utc_ms)
        VALUES('seller_001','model-both','provider-1','up-both','Invalid Both',1,1,1,3,?,?)""",
        (now, now),
    )
    expect_integrity_error(
        db,
        """INSERT INTO tenant_models
        (tenant_id,public_model_id,provider_id,upstream_model_id,display_name,is_default,is_fallback,is_active,sort_order,created_at_utc_ms,updated_at_utc_ms)
        VALUES('seller_001','model-inactive-fallback','provider-1','up-inactive','Inactive Fallback',0,1,0,4,?,?)""",
        (now, now),
    )
    expect_integrity_error(
        db,
        """INSERT INTO tenant_models
        (tenant_id,public_model_id,provider_id,upstream_model_id,display_name,is_default,is_fallback,is_active,sort_order,created_at_utc_ms,updated_at_utc_ms)
        VALUES('seller_001','model-inactive-default','provider-1','up-inactive-default','Inactive Default',1,0,0,5,?,?)""",
        (now, now),
    )
    db.execute(
        """INSERT INTO tenant_providers
        (provider_id,tenant_id,provider_name,base_url,token_ciphertext,token_nonce,token_tag,key_version,metadata_json,status,created_at_utc_ms,updated_at_utc_ms)
        VALUES('provider-2','seller_002','Other Provider','https://provider-two.example.net/v1','cipher','nonce','tag',1,'{}','active',?,?)""",
        (now, now),
    )
    db.execute(
        """INSERT INTO tenant_models
        (tenant_id,public_model_id,provider_id,upstream_model_id,display_name,is_default,is_fallback,is_active,sort_order,created_at_utc_ms,updated_at_utc_ms)
        VALUES('seller_002','model-default','provider-2','up-default','Seller Two Default',1,0,1,0,?,?)""",
        (now, now),
    )
    db.execute(
        """INSERT INTO tenant_models
        (tenant_id,public_model_id,provider_id,upstream_model_id,display_name,is_default,is_fallback,is_active,sort_order,created_at_utc_ms,updated_at_utc_ms)
        VALUES('seller_002','model-fallback','provider-2','up-fallback','Seller Two Fallback',0,1,1,0,?,?)""",
        (now, now),
    )
    assert db.execute("SELECT count(*) FROM tenant_models WHERE public_model_id='model-fallback' AND is_fallback=1").fetchone()[0] == 2

    # Memberships and credential rows are tenant-scoped.
    db.execute("INSERT INTO admin_identities(admin_id,username,status,created_at_utc_ms,updated_at_utc_ms) VALUES('admin-1','seller-admin','active',?,?)", (now, now))
    db.execute("INSERT INTO tenant_admins(tenant_id,admin_id,role,status,created_at_utc_ms) VALUES('seller_002','admin-1','admin','active',?)", (now,))
    db.execute(
        """INSERT INTO tenant_admin_credentials(tenant_id,admin_id,credential_ciphertext,credential_nonce,credential_tag,key_version,updated_at_utc_ms)
           VALUES('seller_002','admin-1','cipher','nonce','tag',1,?)""",
        (now,),
    )
    assert db.execute("SELECT count(*) FROM tenant_admin_credentials WHERE tenant_id='seller_001'").fetchone()[0] == 0

    expect_integrity_error(
        db,
        """INSERT INTO admin_sessions(token_hash,tenant_id,admin_id,expires_at_utc_ms,revoked,created_at_utc_ms)
           VALUES('bad-admin-session','seller_001','admin-1',?,0,?)""",
        (now + 100000, now),
    )
    db.execute(
        """INSERT INTO admin_sessions(token_hash,tenant_id,admin_id,expires_at_utc_ms,revoked,created_at_utc_ms)
           VALUES('valid-admin-session','seller_002','admin-1',?,0,?)""",
        (now + 100000, now),
    )

    # Migration codes are tenant-scoped, expire, and can be consumed only once.
    db.execute(
        "INSERT INTO migration_codes(code_hash,voucher_id,used,expires_at_utc_ms,created_at_utc_ms,tenant_id) VALUES('move-code','legacy-voucher',0,?, ?, 'seller_001')",
        (now + 900_000, now),
    )
    consumed = db.execute(
        "UPDATE migration_codes SET used=1 WHERE tenant_id='seller_001' AND code_hash='move-code' AND used=0 AND expires_at_utc_ms>? RETURNING voucher_id",
        (now,),
    ).fetchone()
    assert consumed == ("legacy-voucher",)
    replay = db.execute(
        "UPDATE migration_codes SET used=1 WHERE tenant_id='seller_001' AND code_hash='move-code' AND used=0 AND expires_at_utc_ms>? RETURNING voucher_id",
        (now,),
    ).fetchone()
    assert replay is None
    expect_integrity_error(
        db,
        "UPDATE migration_codes SET voucher_id='seller2-voucher' WHERE code_hash='move-code'",
        (),
    )
    expect_integrity_error(
        db,
        "UPDATE voucher_idempotency SET package_id='seller2-pkg' WHERE idempotency_key='legacy-idem'",
        (),
    )
    rebound = db.execute(
        """UPDATE vouchers SET bound_device_hash='new-device',device_fingerprint_short='newfp'
           WHERE tenant_id='seller_001' AND id='legacy-voucher'
             AND bound_device_hash IS NOT NULL AND bound_device_hash<>'new-device'
             AND is_banned=0 AND expires_at_utc_ms>?""",
        (now,),
    )
    assert rebound.rowcount == 1
    db.execute("UPDATE sessions SET revoked=1 WHERE tenant_id='seller_001' AND voucher_id='legacy-voucher'")
    db.execute(
        """INSERT INTO sessions(session_hash,tenant_id,voucher_id,device_hash,expires_at_utc_ms,revoked,created_at_utc_ms)
           VALUES('migrated-session','seller_001','legacy-voucher','new-device',?,0,?)""",
        (now + 30 * 86_400_000, now),
    )
    assert db.execute("SELECT revoked FROM sessions WHERE session_hash='legacy-session'").fetchone()[0] == 1
    assert db.execute("SELECT device_hash FROM sessions WHERE session_hash='migrated-session'").fetchone()[0] == "new-device"
    assert db.execute("SELECT expires_at_utc_ms FROM vouchers WHERE id='legacy-voucher'").fetchone()[0] == now + 30 * 86_400_000

    # Disabled tenant is represented explicitly and can be denied by the Worker resolver.
    db.execute("UPDATE tenants SET status='disabled' WHERE tenant_id='seller_002'")
    assert db.execute("SELECT status FROM tenants WHERE tenant_id='seller_002'").fetchone()[0] == "disabled"

    # Renewal receipts are unique per consumed voucher and tenant-scoped to both vouchers.
    db.execute(
        """INSERT INTO vouchers(id,tenant_id,username,voucher_hash,expires_at_utc_ms,is_banned,created_at_utc_ms,package_id)
           VALUES('renewal-code','seller_001','legacy-user','renewal-code-hash',?,0,?,'basic')""",
        (now + 30 * 86_400_000, now),
    )
    db.execute(
        """INSERT INTO voucher_renewals
           (tenant_id,consumed_voucher_id,active_voucher_id,device_hash,extended_by_ms,expires_at_utc_ms,created_at_utc_ms)
           VALUES('seller_001','renewal-code','legacy-voucher',?, ?, ?, ?)""",
        ("c" * 64, 30 * 86_400_000, now + 60 * 86_400_000, now),
    )
    assert db.execute(
        "SELECT active_voucher_id FROM voucher_renewals WHERE tenant_id='seller_001' AND consumed_voucher_id='renewal-code'"
    ).fetchone()[0] == "legacy-voucher"
    assert db.execute(
        "SELECT expires_at_utc_ms FROM voucher_renewals WHERE tenant_id='seller_001' AND consumed_voucher_id='renewal-code'"
    ).fetchone()[0] == now + 60 * 86_400_000
    expect_integrity_error(
        db,
        "UPDATE voucher_renewals SET expires_at_utc_ms=? WHERE tenant_id='seller_001' AND consumed_voucher_id='renewal-code'",
        (now + 90 * 86_400_000,),
    )
    expect_integrity_error(
        db,
        "DELETE FROM voucher_renewals WHERE tenant_id='seller_001' AND consumed_voucher_id='renewal-code'",
        (),
    )
    assert db.execute(
        "SELECT count(*) FROM voucher_renewals WHERE tenant_id='seller_001' AND consumed_voucher_id='renewal-code'"
    ).fetchone()[0] == 1
    expect_integrity_error(
        db,
        """INSERT INTO voucher_renewals
           (tenant_id,consumed_voucher_id,active_voucher_id,device_hash,extended_by_ms,expires_at_utc_ms,created_at_utc_ms)
           VALUES('seller_001','renewal-code','legacy-voucher',?, ?, ?, ?)""",
        ("c" * 64, 30 * 86_400_000, now + 90 * 86_400_000, now),
    )
    db.execute(
        """INSERT INTO vouchers(id,tenant_id,username,voucher_hash,expires_at_utc_ms,is_banned,created_at_utc_ms,package_id)
           VALUES('renewal-code-cross','seller_001','legacy-user','renewal-code-cross-hash',?,0,?,'basic')""",
        (now + 30 * 86_400_000, now),
    )
    expect_integrity_error(
        db,
        """INSERT INTO voucher_renewals
           (tenant_id,consumed_voucher_id,active_voucher_id,device_hash,extended_by_ms,expires_at_utc_ms,created_at_utc_ms)
           VALUES('seller_001','renewal-code-cross','seller2-voucher',?, ?, ?, ?)""",
        ("c" * 64, 30 * 86_400_000, now + 60 * 86_400_000, now),
    )
    assert db.execute("PRAGMA foreign_key_check").fetchall() == []

    verify_renewal_batch_atomicity()
    print("PASS: tenant isolation, renewal receipt constraints, and atomic rollback when consume/extend/session updates no-op.")
    db.close()


if __name__ == "__main__":
    run()
