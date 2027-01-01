-- Add an explicit provider protocol selector. Existing providers retain
-- their current OpenAI-compatible behavior until changed by a tenant admin.
ALTER TABLE tenant_providers
  ADD COLUMN adapter_type TEXT NOT NULL DEFAULT 'openai_compatible'
  CHECK (adapter_type IN ('openai_compatible','gemini_native','claude_native'));
