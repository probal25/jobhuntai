# Progress

Legend: [ ] todo, [~] in progress, [x] done. Last updated: 2026-12-08

## Phase 0: Security
- [ ] Rotate Gmail app password (manual, owner)
- [ ] Invalidate LinkedIn session (manual, owner)
- [x] Move secrets out of `application.properties` (env vars + gitignored `application-local.properties`, which holds the current values so the app still runs)
- [x] Untrack `linkedin-cookies.json` and `target/`, update `.gitignore` (cookies moved to `config/`; staged, not committed)
- [ ] Decide on git history purge (needs owner approval)

## Phase 1: Orchestrator quick wins
- [x] 1.1 Persist rejected jobs (new `AUTO_REJECTED` status; existing MySQL needs `ALTER TABLE job_applications MODIFY status VARCHAR(32) NOT NULL;`)
- [x] 1.2 Remove `@Transactional` from `runWorkflow()`
- [x] 1.3 Per-job try/catch
- [x] 1.4 Link normalization
- [x] 1.5 Java pre-filter
- [x] 1.6 README/config fixes

## Phase 2: Triage efficiency
- [x] 2.1 Prompt shrunk ~24k chars -> ~8k chars (+ job); warns when prompt tokens >= num-ctx - num-predict. Old worst case (~10k tokens) exceeded the 8192 window
- [x] 2.2 Static system message (rules + resume), job in user message; `keep_alive` 30m
- [x] 2.3 Schema-constrained output via `BeanOutputConverter` schema -> Ollama `format`
- [x] 2.4 Java-computed score/match/recommendation; out-of-range components clamped instead of rejecting
- [x] 2.5 Split into TriageAgent / TriagePromptBuilder / TriageAssessment / TriageDecision / TriageResult (1166 -> ~110 lines)

## Phase 3: Resume tailoring
- [x] 3.1 JSON edits from LLM (`TailoredResume`: summary + per-entry bullets by sourceIndex)
- [x] 3.2 Java injection with escaping (`MasterResumeDocument`, `LatexText`)
- [x] 3.3 Fact validator (`ResumeFactGuard`: unknown tech-like terms and numbers -> original text kept)
- [x] 3.4 PdfGeneratorService: temp dir, timeout, -halt-on-error/-no-shell-escape, single pass, verifies PDF, configurable paths

## Phase 4: Throughput and scraping
- [x] 4.1 Scraper streams jobs to a bounded worker pool (`job.workflow.llm-parallelism`); one run at a time
- [x] 4.2 Heavy resources blocked, login-wall abort, expired `li_at` warning, cookie expiry/sameSite honored, known links skipped before opening, full descriptions fetched from job pages, per-run cap
- [x] 4.3 `job.scraper.sites[*]` overrides with flat defaults
- [x] 4.4 `WorkflowScheduler` (cron, default 08:00/18:00), enabled only by `job.workflow.auto-run=true`

## Phase 5: Hygiene
- [x] 5.1 Flyway (V1 baseline, V2 status ENUM -> VARCHAR(32)), `ddl-auto=validate`. `idx_link` was NOT dropped: in the live DB it is the only unique key on `link`. Verified on scratch databases (baselined existing + fresh); live `jobagent` untouched
- [x] 5.2 Tests: link normalizer, pre-filter, triage decision/parse, resume tailoring + real pdflatex compile, scraper parsing, orchestrator routing/concurrency/single-run guard
- [x] 5.3 Run summary now includes scrape time and per-stage call count / avg / total for triage and tailoring

## Phase 6: UI / dashboard
- [x] 6.1 Per-status counts, tabs for all 7 statuses (incl. Offered, Auto-rejected), header text fixed, Tailwind vendored (`static/vendor/tailwind-play.js`), resume panel hidden when empty, MockMvc test
- [x] 6.1b Redesign: light inbox layout (job list left, detail pane right), plain-text resume tab with LaTeX source behind a toggle, J/K/A/R shortcuts (pulled forward from 6.4), redirects keep you on the current tab
- [x] 6.2 `GET /status` (JSON `WorkflowStatus`: phase, live counters, last run), header status text polled every 3s while running, Run button disabled while running, "Run finished" bar with Reload; `startAsync()` claims the run slot synchronously (replaces `@Async runWorkflowAsync`)
- [x] 6.3 Approve returns at once; `ApprovalService` compiles the PDF and sends the email on a background thread and stores each outcome per job (Flyway V3: `pdf_status`, `email_status`, `pdf_path`, `delivery_error`, `delivered_at`, `delivery_attempt`, `previous_status`). Detail pane shows PDF/email state (polls `GET /delivery/{id}` while running), the error, Retry (email only if the PDF exists), Download PDF (`GET /jobs/{id}/resume.pdf`). One-step undo for approve / reject / moves (flash bar Undo, U key, "Move back to ..." button). Restart marks unfinished deliveries failed
- [x] 6.4 Score breakdown stored as JSON (Flyway V4 `triage_breakdown`; the plan said V3, which 6.3 used) and shown as six component bars, location/visa/seniority checks, matched/missing skills, red flags and recommendation. "Changes" tab: line diff of the tailored resume against the master with word highlights and collapsed unchanged runs. PDF "Preview" (inline) next to Download. List search (`/` key), sort (best match / newest / company) and minimum score, kept in tab links, J/K and the redirect after every action. Shortcuts were already done in 6.1b
- [x] 6.5 Settings page (target countries, excluded title keywords, parallel LLM workers; stored in `app_settings`, Flyway V5, over application.properties; reset to defaults; refused while a run is active; read-only configuration summary). Pre-filter, triage prompt and parallelism now read the settings at use time (prompt rebuilt only when the countries change, so Ollama's KV-cache reuse is kept). Stats page: KPI row, pipeline funnel, jobs per week (with table view), match-score distribution, average score by component, top missing / matched skills. Jobs / Stats / Settings nav on every page

- [x] 6.6 Plain-language job search and saved searches. Searches page (Jobs / Searches / Stats / Settings nav): describe the job, Ollama extracts roles, skills, locations, countries, work type, level and posting age (schema-constrained, prompt `prompts/search-intent-system.txt`), `SearchPlanner` makes at most 8 queries (location × role, role AND up to 2 skills, duplicates of saved searches flagged and unticked), the user edits and ticks rows, can add missing countries to target countries, then Save or Save and run. Searches stored in `saved_searches` (Flyway V6); the 10 `job.scraper.endpoint-list` URLs are imported once (flag `searches.imported` in `app_settings`), after which the DB is the only source; runs use the enabled searches and stop with a message when none are enabled (the Run button refuses up front). If Ollama fails, the error is shown with an empty row to fill in by hand. `SettingsService.reset()` now deletes only its own three rows. Settings page wording: settings are in the database and every run uses the current values.
## Log
- 2026-12-08: Phase 6.5 done. Verified: `mvn -q test` (86 tests; new: JobStats, SettingsService incl. pre-filter and prompt following saved settings, stats/settings MockMvc); headless-Chrome screenshots of the stats page (synthetic sample data), settings page and the new nav; end to end on a throwaway MySQL DB (`jobagent_scratch_v65`, dropped afterwards): V1-V5 applied fresh, `ddl-auto=validate` passed, the stats query (constructor projection with the JSON converter and the pre-filter `case`) returned the expected figures, settings saved, survived a restart and were cleared by reset, an out-of-range value was refused. Found and fixed: a skill listed twice in one job with different case was counted twice. NOT verified: a real run using changed settings (needs LinkedIn + Ollama; covered by unit tests), and the pages in a live browser. "Rejected" jobs can't be placed in the funnel (only the current status is stored), and the page says so.
- 2026-12-08: Phase 6.4 done. Verified: `mvn -q test` (all green, new tests for ResumeDiff, ListView, the breakdown JSON converter, orchestrator storing breakdowns, controller filtering/rendering); headless-Chrome screenshots of breakdown, Changes tab (real master resume with two rewritten bullets) and a filtered list; end to end on a throwaway MySQL DB (`jobagent_scratch_v64`, dropped afterwards): V1-V4 applied fresh, `ddl-auto=validate` passed with the JSON column, all three sort orders correct, min score and search (incl. `c++`) correct, unreadable breakdown JSON still renders, breakdown survives a save. NOT verified: breakdowns written by a real triage run (needs Ollama; covered by the orchestrator unit test), and the page in a live browser. Jobs triaged before V4 have no breakdown (the page says so). A non-numeric `min` in a hand-typed URL returns 400.
- 2026-12-08: Phase 6.3 done. Verified: `mvn -q test` (51 tests, incl. 13 ApprovalService unit tests covering undo during compile and undo + re-approve); headless-Chrome screenshots of the MockMvc-rendered page (approved job with failed email, delivery in progress, Undo flash bar); end to end on a throwaway MySQL DB (`jobagent_scratch_v63`, dropped afterwards): V1-V3 applied fresh, `ddl-auto=validate` passed, approve returned in ~70 ms, real pdflatex PDF downloaded, broken LaTeX recorded as PDF failed, retry after fixing it worked, undo deleted the PDF, restart marked a stuck delivery failed. NOT verified: a real email send (mail username was blanked on purpose), the baseline-at-V1 path for the live DB (V3 is a plain ALTER and runs on the next start), and the polling/reload in a live browser. Undo cannot recall an email that was already sent.
- 2026-12-07: Phase 6.2 done. Last-run info is in memory only (cleared on restart). Banner checked via headless-Chrome screenshots with stubbed status data; not yet seen during a real run.
- 2026-12-07: Redesigned the dashboard as an inbox (owner disliked the dark card design). Checked with a headless-Chrome screenshot of the MockMvc-rendered page; not yet run against the live DB.
- 2026-12-07: Phase 6.1 done. Rendered via MockMvc only; not yet eyeballed in a browser. The vendored Tailwind play script (v3.4.17) compiles classes at runtime, so the dynamic tab colours work, but it is a 400 KB script, not a production build.
- 2026-12-07: Phase 5 done. The live `jobagent` DB (103 PENDING_REVIEW rows) still has the old ENUM: it migrates on the next app start (V2). Until then AUTO_REJECTED saves would fail.
- 2026-12-07: Phase 4 done (unit-tested; NOT run against live LinkedIn/Ollama). Detail-page selectors and login-wall detection are untested against the real site. Default cron is twice a day, not hourly.
- 2026-12-06: Phase 3 done. FOUND: the old `injectContent` regex never matched, so every PDF generated before this was the UNTAILORED master resume. Old stored `tailoredResume` rows are not complete documents; they fall back to the master. Real pdflatex compile verified in a test; LLM path NOT yet run against live Ollama.
- 2026-12-06: Phase 2 done. Also fixed a Phase 1 gap: failed triage (Ollama/parse error) is no longer saved as AUTO_REJECTED; it is retried. NOT yet verified against a live Ollama/qwen2.5:7b run.
- 2026-12-06: Plan created.
- 2026-12-06: Phase 0 code and Phase 1 implemented; compiles, new unit tests pass. Not committed. Owner must still rotate the Gmail password, invalidate the LinkedIn session, and decide on history purge (repo has remote `origin`).
- 2026-12-08: Phase 6.6 done. Verified: `mvn -q test` (110 tests; new: SearchQuery incl. an exact round trip of all 10 configured URLs, SearchPlanner, SearchIntentParser, SavedSearchService import-once, orchestrator with and without enabled searches, Searches MockMvc, Run refused without searches); headless-Chrome screenshots of the Searches page, the review table and the Settings page; end to end on a throwaway MySQL DB (`jobagent_scratch_v66`, dropped afterwards): V1-V6 applied, `validate` passed, 10 of 10 URLs imported and not re-imported after a restart, save with a new country (Ireland added to target countries), enable/disable/delete, Settings reset kept the import flag, a run with no enabled search stopped with the message. Live parses with Ollama qwen2.5:7b of 5 example requests: first tries turned "Berlin" into "Germany", invented "Onsite" for a city and reordered skills; fixed in the prompt, plus a code check that drops a work type the request does not mention, plus a `countries` field so a city in a target country does not offer itself as a country. NOT verified: a real LinkedIn scrape of the generated URLs (no scraping done; URLs are checked against the format of the existing ones), Save and run against LinkedIn, and the pages in a live browser.
- 2026-12-08: Settings page: saved searches moved out of the read-only Configuration box into their own section ("N searches enabled", link to Manage searches); settings form corners no longer clipped by the footer. Verified: `mvn -q test` (110 tests, settings test now checks the section) and a headless-Chrome screenshot. NOT verified in a live browser.
