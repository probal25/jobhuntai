# Optimization Plan

Status/progress is tracked in [progress.md](progress.md). The older, separate
resume/PDF plan is in `../improvements-plan.md`.

## Phase 0: Security (first)
- Secrets are committed: Gmail password and DB password in `application.properties`,
  a live LinkedIn session in `linkedin-cookies.json`, and `target/` is tracked.
- Rotate the Gmail app password; log out of LinkedIn to invalidate the cookies.
- Move secrets to env vars or an untracked `application-local.properties`.
- `git rm --cached` the cookies file and `target/`; add both to `.gitignore`.
- Decide on history purge (`git filter-repo`) only with the owner's approval.
- `TriageAgent` prompt is ~440 lines vs `num-ctx=8192`: likely silent truncation (measured in 2.1).

## Phase 1: Orchestrator quick wins
1. Persist rejected jobs (`REJECTED` + score) so they are not re-triaged.
2. Remove `@Transactional` from `runWorkflow()`; save per job.
3. Try/catch per job so one failure does not abort the batch.
4. Normalize links (strip tracking params, key on job ID) before `existsByLink`.
5. Java pre-filter (title / seniority / location keywords) before triage.
6. Fix README/config mismatch (MySQL vs H2, H2 console enabled, install steps).

## Phase 2: Triage efficiency
1. Log prompt token counts to confirm truncation; shrink the prompt, move static rules into Java config.
2. Static prefix first (resume + rules), job last, for KV-cache reuse; set `keep_alive`.
3. Spring AI `BeanOutputConverter` structured output; delete manual parsing/validation.
4. LLM extracts facts only; Java computes score and match decision.
5. Split `TriageAgent` into prompt builder, result model, validator.

## Phase 3: Resume tailoring
1. LLM returns JSON edits (bullets per section) instead of a full `.tex`.
2. Inject in Java with LaTeX escaping.
3. Validator rejects technologies/titles absent from the master resume.
4. `PdfGeneratorService`: per-job temp dir, process timeout, exit-code checks, single compile unless refs need two.

## Phase 4: Throughput and scraping
1. Producer/consumer pipeline, bounded pool matched to `OLLAMA_NUM_PARALLEL`.
2. Scraper: reuse browser/context, block images/fonts, expired-cookie detection.
3. Per-site scraper config instead of catch-all selectors.
4. Enable cron behind `job.workflow.auto-run`.

## Phase 5: Hygiene
- Flyway. (Correction: `idx_link` is the only unique key on `link` in the live DB, so it must stay.)
- Tests: rule engine, link normalization, LaTeX validator.
- Per-stage timing and counters in the run summary.

## Phase 6: UI / dashboard
Findings: tailored-resume panel is mislabelled "Markdown" and now shows LaTeX; approve does PDF + email
inside the request and hides failures; `AUTO_REJECTED` and `OFFERED` have no tab; no run feedback;
Applied/Interviewing counts use the displayed list size; header says H2; Tailwind loads from a CDN.
1. Fixes: real per-status counts, tabs for every status, header text, vendored Tailwind (offline).
2. Run status: `/status` JSON + polling banner (running/idle, progress, last-run summary), Run button disabled while running.
3. Approve flow: PDF + email async, show result, PDF download link, undo for reject/approve.
4. Review UX: collapsed cards, score breakdown (needs Flyway V3 to store triage components), resume diff / PDF preview, keyboard shortcuts, sort/search/filter.
5. Optional: settings page (countries, excluded keywords, parallelism), stats view.

## Order
Phase 0 → Phase 1 (one commit per item) → 2.1 (measure truncation) → rest by payoff, then Phase 6 (UI).
