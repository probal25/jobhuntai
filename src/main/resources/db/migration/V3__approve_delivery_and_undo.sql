-- Phase 6.3: approve runs the PDF compile and the email in the background.
-- Each step's outcome is stored per job so the dashboard can show it and offer a retry.
-- previous_status backs the one-step undo for approve / reject / transitions.
-- delivery_attempt increases on every approve or retry; a background task only writes its result
-- while the attempt it was started for is still the current one (so undo + re-approve is safe).
ALTER TABLE job_applications
  ADD COLUMN previous_status  VARCHAR(32)   DEFAULT NULL,
  ADD COLUMN pdf_status       VARCHAR(16)   DEFAULT NULL,
  ADD COLUMN pdf_path         VARCHAR(1024) DEFAULT NULL,
  ADD COLUMN email_status     VARCHAR(16)   DEFAULT NULL,
  ADD COLUMN delivery_error   VARCHAR(2000) DEFAULT NULL,
  ADD COLUMN delivery_attempt INT           NOT NULL DEFAULT 0,
  ADD COLUMN delivered_at     DATETIME(6)   DEFAULT NULL;
