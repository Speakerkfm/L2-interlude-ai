-- Wi 3.2 clan-bridge: L3 council audit trail (§7.4.6 — including REJECTED).
-- Clans/wars/treasury themselves belong to the engine (LivingClans/ClanWars) —
-- documented deviation from Appendix B (no duplicate tables).
CREATE TABLE IF NOT EXISTS council_decision (
  id             BIGINT PRIMARY KEY AUTO_INCREMENT,
  clan_id        INT NOT NULL,
  decision_point ENUM('WAR_REVIEW','POST_BATTLE_REVIEW','DIPLOMACY_REPLY','ALLIANCE_REVIEW','BUDGET_ALLOC','RECRUIT_REVIEW') NOT NULL,
  action         VARCHAR(32) NOT NULL,
  params_json    TEXT,
  confidence     FLOAT,
  rationale      VARCHAR(255),
  verdict        ENUM('APPLIED','REJECTED','FALLBACK') NOT NULL,
  reject_reason  VARCHAR(255) NULL,
  created_at     TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  INDEX idx_clan (clan_id, created_at)
);
