-- JOB 3: tenant-scoped default and fallback model selection.
-- Existing tenant model mappings remain valid; no tenant gets an implicit fallback.
ALTER TABLE tenant_models
  ADD COLUMN is_fallback INTEGER NOT NULL DEFAULT 0 CHECK (is_fallback IN (0,1));

CREATE UNIQUE INDEX IF NOT EXISTS uq_tenant_models_default
  ON tenant_models(tenant_id)
  WHERE is_default=1;

CREATE UNIQUE INDEX IF NOT EXISTS uq_tenant_models_fallback
  ON tenant_models(tenant_id)
  WHERE is_fallback=1;


CREATE TRIGGER IF NOT EXISTS trg_tenant_model_default_fallback_exclusive_insert
BEFORE INSERT ON tenant_models
WHEN NEW.is_default=1 AND NEW.is_fallback=1
BEGIN
  SELECT RAISE(ABORT,'a tenant model cannot be both default and fallback');
END;

CREATE TRIGGER IF NOT EXISTS trg_tenant_model_default_fallback_exclusive_update
BEFORE UPDATE OF is_default,is_fallback ON tenant_models
WHEN NEW.is_default=1 AND NEW.is_fallback=1
BEGIN
  SELECT RAISE(ABORT,'a tenant model cannot be both default and fallback');
END;

CREATE TRIGGER IF NOT EXISTS trg_tenant_model_fallback_active_insert
BEFORE INSERT ON tenant_models
WHEN NEW.is_fallback=1 AND NEW.is_active=0
BEGIN
  SELECT RAISE(ABORT,'fallback model must be active');
END;

CREATE TRIGGER IF NOT EXISTS trg_tenant_model_fallback_active_update
BEFORE UPDATE OF is_fallback,is_active ON tenant_models
WHEN NEW.is_fallback=1 AND NEW.is_active=0
BEGIN
  SELECT RAISE(ABORT,'fallback model must be active');
END;

CREATE TRIGGER IF NOT EXISTS trg_tenant_model_default_active_insert
BEFORE INSERT ON tenant_models
WHEN NEW.is_default=1 AND NEW.is_active=0
BEGIN
  SELECT RAISE(ABORT,'default model must be active');
END;

CREATE TRIGGER IF NOT EXISTS trg_tenant_model_default_active_update
BEFORE UPDATE OF is_default,is_active ON tenant_models
WHEN NEW.is_default=1 AND NEW.is_active=0
BEGIN
  SELECT RAISE(ABORT,'default model must be active');
END;
