-- Phase 6.5: settings edited on the dashboard. Only overridden values are stored; anything
-- missing here falls back to application.properties. "Reset to defaults" deletes the rows.
CREATE TABLE app_settings (
  name       VARCHAR(64)  NOT NULL,
  value      TEXT         NOT NULL,
  updated_at DATETIME(6)  NOT NULL,
  PRIMARY KEY (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
