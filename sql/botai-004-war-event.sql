-- Wi 4.1: war_event (Прил. B). Deviation §0.1 p.7 documented in the spec:
-- §8.6 requires war-less skirmishes to be recorded, so war_id is nullable and
-- clan columns are explicit (engine wars have no botai war ids).
CREATE TABLE IF NOT EXISTS war_event (
  id             BIGINT PRIMARY KEY AUTO_INCREMENT,
  war_id         BIGINT NULL,
  event_type     ENUM('SKIRMISH','MASS_BATTLE','SPOT_CONTEST','EPIC','RAID_BOSS','PK','AMBUSH') NOT NULL,
  attacker_clan  INT NULL,
  victim_clan    INT NULL,
  winner_clan    INT NULL,
  participants   INT NOT NULL DEFAULT 0,
  spot           VARCHAR(64),
  note           VARCHAR(190),
  created_at     TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  INDEX idx_type_created (event_type, created_at),
  INDEX idx_war (war_id, created_at)
);
