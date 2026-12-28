-- Remove the retired permanent admin login counter.
-- Worker code no longer reads or writes this table.
DROP TABLE IF EXISTS admin_quota;
