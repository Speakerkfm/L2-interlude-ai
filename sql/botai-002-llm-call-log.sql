-- Wi 3.1 llm-gateway: call log required by TDD §7.6 (tokens/decision KPI §14.1).
-- Idempotent; run by scripts/botai-migrate.sh against the dev schema.

CREATE TABLE IF NOT EXISTS llm_call_log (
  id                BIGINT PRIMARY KEY AUTO_INCREMENT,
  ts                TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  purpose           VARCHAR(32)  NOT NULL,          -- WAR_REVIEW / DIPLOMACY_REPLY / ...
  model             VARCHAR(64)  NOT NULL,
  tokens_prompt     INT          NOT NULL DEFAULT 0,
  tokens_completion INT          NOT NULL DEFAULT 0,
  cache_hit         TINYINT      NOT NULL DEFAULT 0,
  degraded          TINYINT      NOT NULL DEFAULT 0,
  ok                TINYINT      NOT NULL DEFAULT 0,
  decision          VARCHAR(255) NULL,              -- action chosen / fallback / error tag
  INDEX idx_llm_call_ts (ts)
);
