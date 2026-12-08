-- Phase 6.6: the LinkedIn searches a run visits, managed on the Searches page.
-- On first start the URLs in job.scraper.endpoint-list are imported here once (flag
-- 'searches.imported' in app_settings); after that this table is the only source.
CREATE TABLE saved_searches (
  id                 BIGINT        NOT NULL AUTO_INCREMENT,
  keywords           VARCHAR(500)  NOT NULL,
  location           VARCHAR(200)  NOT NULL DEFAULT '',
  posted_within_days INT           DEFAULT NULL,
  work_type          VARCHAR(16)   DEFAULT NULL,
  experience         VARCHAR(16)   DEFAULT NULL,
  extra_params       VARCHAR(1000) DEFAULT NULL,
  enabled            BIT(1)        NOT NULL DEFAULT b'1',
  source_text        VARCHAR(1000) DEFAULT NULL,
  created_at         DATETIME(6)   NOT NULL,
  PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
