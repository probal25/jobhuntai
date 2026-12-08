-- Per-search results: which saved search found each job, and how each search's last visit went.
ALTER TABLE job_applications
  ADD COLUMN saved_search_id BIGINT DEFAULT NULL,
  ADD CONSTRAINT fk_job_saved_search FOREIGN KEY (saved_search_id) REFERENCES saved_searches (id) ON DELETE SET NULL;

ALTER TABLE saved_searches
  ADD COLUMN last_run_at  DATETIME(6) DEFAULT NULL,
  ADD COLUMN last_outcome VARCHAR(16) DEFAULT NULL,
  ADD COLUMN last_cards   INT         DEFAULT NULL,
  ADD COLUMN last_known   INT         DEFAULT NULL,
  ADD COLUMN last_new     INT         DEFAULT NULL,
  ADD COLUMN empty_streak INT         NOT NULL DEFAULT 0;
