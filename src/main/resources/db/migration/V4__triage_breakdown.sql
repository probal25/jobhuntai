-- Phase 6.4: the triage components behind match_score (six scores, eligibility checks, skills,
-- red flags, recommendation) as JSON, for the dashboard's score breakdown.
-- NULL for jobs triaged before this migration and for pre-filter rejections.
ALTER TABLE job_applications ADD COLUMN triage_breakdown TEXT DEFAULT NULL;
