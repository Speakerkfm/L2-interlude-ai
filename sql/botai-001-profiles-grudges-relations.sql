-- Wi 2.1 persistence-core: Appendix B tables needed by Phase 2.
-- Idempotent; run by scripts/botai-migrate.sh against the dev schema.
-- war_* tables deferred to Phase 3 (documented deviation in the Wi 2.1 spec).

CREATE TABLE IF NOT EXISTS bot_profile (
  bot_id         INT PRIMARY KEY,
  bot_name       VARCHAR(35) NOT NULL,
  aggression     FLOAT NOT NULL DEFAULT 0.5,
  loyalty        FLOAT NOT NULL DEFAULT 0.5,
  greed          FLOAT NOT NULL DEFAULT 0.5,
  discipline     FLOAT NOT NULL DEFAULT 0.5,
  risk_tolerance FLOAT NOT NULL DEFAULT 0.5,
  chattiness     FLOAT NOT NULL DEFAULT 0.5,
  ambition       FLOAT NOT NULL DEFAULT 0.5,
  is_leader      TINYINT NOT NULL DEFAULT 0,
  updated_at     TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS bot_grudge (
  id             BIGINT PRIMARY KEY AUTO_INCREMENT,
  victim_id      INT NOT NULL,
  killer_id      INT NOT NULL,
  killer_is_pc   TINYINT NOT NULL DEFAULT 0,
  spot           VARCHAR(64),
  severity       INT NOT NULL DEFAULT 1,
  decay_at       TIMESTAMP NULL,
  settled        TINYINT NOT NULL DEFAULT 0,
  created_at     TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  INDEX idx_victim (victim_id, settled),
  INDEX idx_killer (killer_id)
);

CREATE TABLE IF NOT EXISTS bot_relations (
  bot_a          INT NOT NULL,
  bot_b          INT NOT NULL,
  trust          INT NOT NULL DEFAULT 0,
  updated_at     TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (bot_a, bot_b)
);
