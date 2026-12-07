-- Baseline: the schema Hibernate created before Flyway was introduced.
-- Existing databases are baselined at version 1 (this script is skipped for them).
CREATE TABLE IF NOT EXISTS job_applications (
  id               BIGINT       NOT NULL AUTO_INCREMENT,
  company          VARCHAR(255) NOT NULL,
  created_at       DATETIME(6)  DEFAULT NULL,
  description      VARCHAR(8000) DEFAULT NULL,
  link             VARCHAR(768) NOT NULL,
  match_score      INT          NOT NULL,
  reviewed_at      DATETIME(6)  DEFAULT NULL,
  status           ENUM('APPLIED','APPROVED','INTERVIEWING','OFFERED','PENDING_REVIEW','REJECTED') NOT NULL,
  tailored_resume  LONGTEXT,
  title            VARCHAR(255) NOT NULL,
  triage_reasoning TEXT,
  PRIMARY KEY (id),
  UNIQUE KEY idx_link (link),
  KEY idx_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
