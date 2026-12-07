-- A native MySQL ENUM rejects new status values (e.g. AUTO_REJECTED) until the column is altered.
-- Plain VARCHAR(32) keeps existing values and lets the application add statuses without a migration.
ALTER TABLE job_applications MODIFY status VARCHAR(32) NOT NULL;
