-- Wi 4.7 (§8.5, Прил. B): clan war chest for mercenary contracts.
CREATE TABLE IF NOT EXISTS war_chest (
  clan_id     INT PRIMARY KEY,
  adena       BIGINT NOT NULL DEFAULT 0,
  updated_at  TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);
