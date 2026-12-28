#!/usr/bin/env python3
"""SQLite smoke checks for the production-shaped D1 voucher migration."""
from pathlib import Path
import sqlite3

ROOT = Path(__file__).resolve().parents[1]
MIGRATION = ROOT / "migrations" / "0001_add_voucher_generator_idempotency.sql"
BOOTSTRAP = ROOT / "schema.sql"


def production_shaped_database() -> sqlite3.Connection:
    db = sqlite3.connect(":memory:", isolation_level=None)
    db.executescript(
        """
        CREATE TABLE vouchers (
            id TEXT PRIMARY KEY,
            username TEXT NOT NULL,
            voucher_hash TEXT NOT NULL UNIQUE,
            bound_device_hash TEXT,
            device_fingerprint_short TEXT,
            expires_at_utc_ms INTEGER NOT NULL,
            is_banned INTEGER NOT NULL DEFAULT 0,
            created_at_utc_ms INTEGER NOT NULL,
            activated_at_utc_ms INTEGER
        );
        CREATE TABLE voucher_packages (
            id TEXT PRIMARY KEY,
            name TEXT NOT NULL,
            duration_days INTEGER NOT NULL,
            price_idr INTEGER NOT NULL,
            currency TEXT NOT NULL DEFAULT 'IDR',
            quota_note TEXT NOT NULL DEFAULT '',
            is_active INTEGER NOT NULL DEFAULT 1,
            sort_order INTEGER NOT NULL DEFAULT 0,
            updated_at_utc_ms INTEGER NOT NULL DEFAULT 0
        );
        CREATE TABLE audit_logs (
            id TEXT PRIMARY KEY,
            event_type TEXT NOT NULL,
            actor_fingerprint TEXT NOT NULL,
            detail TEXT NOT NULL,
            created_at_utc_ms INTEGER NOT NULL
        );
        """
    )
    db.executescript(MIGRATION.read_text(encoding="utf-8"))
    return db


def test_existing_database_migration() -> None:
    db = production_shaped_database()
    columns = {row[1] for row in db.execute("PRAGMA table_info(vouchers)")}
    assert "package_id" in columns
    tables = {
        row[0]
        for row in db.execute(
            "SELECT name FROM sqlite_master WHERE type='table'"
        )
    }
    assert "voucher_idempotency" in tables
    assert "activation_rate_limits" in tables

    now = 1_800_000_000_000
    db.execute(
        "INSERT INTO voucher_packages(id, name, duration_days, price_idr, is_active) "
        "VALUES('pkg30', 'Pro', 30, 10000, 1)"
    )
    db.execute("BEGIN")
    db.execute(
        "INSERT INTO voucher_idempotency VALUES(?,?,?,?,?,?,?,?,?,?,?)",
        ("idem-1234567890123456", "hash", "completed", "v1", "ABCD",
         "pkg30", 201, "ciphertext", now, now + 900000, None),
    )
    db.execute(
        """INSERT INTO vouchers
        (id, username, voucher_hash, bound_device_hash, device_fingerprint_short,
         expires_at_utc_ms, is_banned, created_at_utc_ms, activated_at_utc_ms, package_id)
        VALUES(?,?,?,NULL,NULL,
         ? + (SELECT duration_days * 86400000 FROM voucher_packages
              WHERE id=? AND is_active=1 AND duration_days=?),
         0,?,NULL,?)""",
        ("v1", "user1", "hash-v1", now, "pkg30", 30, now, "pkg30"),
    )
    db.execute("COMMIT")
    expiry = db.execute(
        "SELECT expires_at_utc_ms FROM vouchers WHERE id='v1'"
    ).fetchone()[0]
    assert expiry == now + 30 * 86_400_000

    # If package duration changes after pre-read, the guarded INSERT fails and
    # the D1-equivalent transaction rolls back the idempotency row as well.
    try:
        db.execute("BEGIN")
        db.execute(
            "INSERT INTO voucher_idempotency VALUES(?,?,?,?,?,?,?,?,?,?,?)",
            ("idem-race-123456", "hash2", "completed", "v2", "EFGH",
             "pkg30", 201, "ciphertext", now, now + 900000, None),
        )
        db.execute(
            """INSERT INTO vouchers
            (id, username, voucher_hash, bound_device_hash, device_fingerprint_short,
             expires_at_utc_ms, is_banned, created_at_utc_ms, activated_at_utc_ms, package_id)
            VALUES(?,?,?,NULL,NULL,
             ? + (SELECT duration_days * 86400000 FROM voucher_packages
                  WHERE id=? AND is_active=1 AND duration_days=?),
             0,?,NULL,?)""",
            ("v2", "user2", "hash-v2", now, "pkg30", 7, now, "pkg30"),
        )
        db.execute("COMMIT")
        raise AssertionError("package-duration race guard did not reject the insert")
    except sqlite3.IntegrityError:
        db.execute("ROLLBACK")
    assert db.execute(
        "SELECT 1 FROM voucher_idempotency WHERE idempotency_key='idem-race-123456'"
    ).fetchone() is None

    # Atomic fixed-window upsert used by activation protection.
    key = "a" * 64
    for _ in range(6):
        db.execute(
            """INSERT INTO activation_rate_limits
               (key_hash, window_started_at_utc_ms, attempt_count, updated_at_utc_ms)
               VALUES(?,?,1,?)
               ON CONFLICT(key_hash) DO UPDATE SET
                 attempt_count = CASE
                   WHEN activation_rate_limits.window_started_at_utc_ms <= ? - ?
                   THEN 1 ELSE activation_rate_limits.attempt_count + 1 END,
                 window_started_at_utc_ms = CASE
                   WHEN activation_rate_limits.window_started_at_utc_ms <= ? - ?
                   THEN ? ELSE activation_rate_limits.window_started_at_utc_ms END,
                 updated_at_utc_ms = ?""",
            (key, now, now, now, 900000, now, 900000, now, now),
        )
    assert db.execute(
        "SELECT attempt_count FROM activation_rate_limits WHERE key_hash=?", (key,)
    ).fetchone()[0] == 6

    db.execute(
        """UPDATE voucher_idempotency
           SET encrypted_response=NULL, status='purged', ciphertext_purged_at_utc_ms=?
           WHERE encrypted_response IS NOT NULL AND ciphertext_expires_at_utc_ms<=?""",
        (now + 900001, now + 900001),
    )
    tombstone = db.execute(
        "SELECT status, encrypted_response FROM voucher_idempotency "
        "WHERE idempotency_key='idem-1234567890123456'"
    ).fetchone()
    assert tombstone == ("purged", None)
    db.close()


def test_fresh_bootstrap_schema() -> None:
    db = sqlite3.connect(":memory:")
    db.executescript(BOOTSTRAP.read_text(encoding="utf-8"))
    columns = {row[1] for row in db.execute("PRAGMA table_info(vouchers)")}
    assert "package_id" in columns
    db.execute("SELECT * FROM voucher_idempotency LIMIT 0")
    db.execute("SELECT * FROM activation_rate_limits LIMIT 0")
    db.close()



def test_admin_challenge_consumption_is_atomic_and_single_use() -> None:
    """Mirror the Worker's ordered D1 batch against SQLite transaction semantics."""
    db = sqlite3.connect(":memory:", isolation_level=None)
    db.executescript(
        """
        CREATE TABLE admin_challenges (
            challenge_hex TEXT PRIMARY KEY,
            nonce TEXT NOT NULL,
            expires_at_utc_ms INTEGER NOT NULL,
            consumed INTEGER NOT NULL DEFAULT 0
        );
        CREATE TABLE admin_quota (
            id INTEGER PRIMARY KEY CHECK (id = 1),
            successful_logins_used INTEGER NOT NULL DEFAULT 0,
            max_logins INTEGER NOT NULL DEFAULT 50,
            updated_at_utc_ms INTEGER NOT NULL
        );
        INSERT INTO admin_quota VALUES (1, 0, 50, 0);
        """
    )

    def consume_and_reserve(challenge: str, nonce: str, now: int) -> tuple[int, int]:
        db.execute("BEGIN")
        try:
            first = db.execute(
                """UPDATE admin_challenges
                   SET consumed = 1
                   WHERE challenge_hex = ?
                     AND nonce = ?
                     AND consumed = 0
                     AND expires_at_utc_ms > ?
                     AND EXISTS (
                       SELECT 1 FROM admin_quota
                       WHERE id = 1 AND successful_logins_used < max_logins
                     )""",
                (challenge, nonce, now),
            ).rowcount
            second = db.execute(
                """UPDATE admin_quota
                   SET successful_logins_used = successful_logins_used + 1,
                       updated_at_utc_ms = ?
                   WHERE id = 1
                     AND successful_logins_used < max_logins
                     AND changes() = 1""",
                (now,),
            ).rowcount
            db.execute("COMMIT")
            return first, second
        except Exception:
            db.execute("ROLLBACK")
            raise

    now = 1_800_000_000_000
    db.execute(
        "INSERT INTO admin_challenges VALUES (?, ?, ?, 0)",
        ("challenge-once", "nonce-once", now + 300_000),
    )

    # First verification consumes the challenge and reserves exactly one slot.
    assert consume_and_reserve("challenge-once", "nonce-once", now) == (1, 1)
    assert db.execute(
        "SELECT consumed FROM admin_challenges WHERE challenge_hex='challenge-once'"
    ).fetchone()[0] == 1
    assert db.execute(
        "SELECT successful_logins_used FROM admin_quota WHERE id=1"
    ).fetchone()[0] == 1

    # Replaying the same challenge cannot increment the quota again.
    assert consume_and_reserve("challenge-once", "nonce-once", now) == (0, 0)
    assert db.execute(
        "SELECT successful_logins_used FROM admin_quota WHERE id=1"
    ).fetchone()[0] == 1

    # Expired challenges and nonce mismatches must not consume a challenge or quota.
    db.execute(
        "INSERT INTO admin_challenges VALUES (?, ?, ?, 0)",
        ("challenge-expired", "nonce-expired", now),
    )
    assert consume_and_reserve("challenge-expired", "nonce-expired", now) == (0, 0)
    db.execute(
        "INSERT INTO admin_challenges VALUES (?, ?, ?, 0)",
        ("challenge-nonce", "expected-nonce", now + 300_000),
    )
    assert consume_and_reserve("challenge-nonce", "wrong-nonce", now) == (0, 0)

    # A full quota prevents consumption, preserving the challenge state.
    db.execute(
        "UPDATE admin_quota SET successful_logins_used=max_logins WHERE id=1"
    )
    db.execute(
        "INSERT INTO admin_challenges VALUES (?, ?, ?, 0)",
        ("challenge-quota", "nonce-quota", now + 300_000),
    )
    assert consume_and_reserve("challenge-quota", "nonce-quota", now) == (0, 0)
    assert db.execute(
        "SELECT consumed FROM admin_challenges WHERE challenge_hex='challenge-quota'"
    ).fetchone()[0] == 0
    db.close()


if __name__ == "__main__":
    test_existing_database_migration()
    test_fresh_bootstrap_schema()
    test_admin_challenge_consumption_is_atomic_and_single_use()
    print("D1 migration and admin challenge smoke tests passed.")
