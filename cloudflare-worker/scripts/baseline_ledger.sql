-- Records migrations whose changes already exist. Safe to run more than once.
INSERT INTO d1_migrations (name)
SELECT '0001_add_voucher_generator_idempotency.sql'
WHERE EXISTS (SELECT 1 FROM pragma_table_info('vouchers') WHERE name='package_id')
  AND NOT EXISTS (SELECT 1 FROM d1_migrations WHERE name='0001_add_voucher_generator_idempotency.sql');

INSERT INTO d1_migrations (name)
SELECT '0002_remove_admin_login_quota.sql'
WHERE EXISTS (SELECT 1 WHERE NOT EXISTS (SELECT 1 FROM sqlite_master WHERE type='table' AND name='admin_quota'))
  AND NOT EXISTS (SELECT 1 FROM d1_migrations WHERE name='0002_remove_admin_login_quota.sql');

INSERT INTO d1_migrations (name)
SELECT '0009_voucher_renewal_receipts.sql'
WHERE EXISTS (SELECT 1 FROM sqlite_master WHERE type='table' AND name='voucher_renewals')
  AND NOT EXISTS (SELECT 1 FROM d1_migrations WHERE name='0009_voucher_renewal_receipts.sql');

