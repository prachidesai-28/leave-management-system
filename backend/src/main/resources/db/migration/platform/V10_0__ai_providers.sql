-- Module: platform.ai - support multiple admin-configured providers.
ALTER TABLE ai_configuration DROP CONSTRAINT IF EXISTS ai_configuration_provider_check;
ALTER TABLE ai_configuration ADD CONSTRAINT ai_configuration_provider_check
    CHECK (provider IN ('NONE','ANTHROPIC','GEMINI','GROQ','OPENAI','OPENAI_COMPATIBLE'));
-- Base URL is used only by OPENAI_COMPATIBLE and must pass the integration host allowlist.
ALTER TABLE ai_configuration ADD COLUMN base_url VARCHAR(500);

-- Example attendance module permission for HR administrators.
INSERT INTO role_permission (role_code, permission_code) VALUES ('HR_ADMIN', 'attendance.read');
