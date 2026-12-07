# Progress

Legend: [ ] todo, [~] in progress, [x] done. Last updated: 2026-12-06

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
- [ ] 5.1 Flyway, drop `idx_link`
- [~] 5.2 Tests (started: LinkNormalizer + JobPreFilter)
- [ ] 5.3 Run metrics

## Log
- 2026-12-07: Phase 4 done (unit-tested; NOT run against live LinkedIn/Ollama). Detail-page selectors and login-wall detection are untested against the real site. Default cron is twice a day, not hourly.
- 2026-12-06: Phase 3 done. FOUND: the old `injectContent` regex never matched, so every PDF generated before this was the UNTAILORED master resume. Old stored `tailoredResume` rows are not complete documents; they fall back to the master. Real pdflatex compile verified in a test; LLM path NOT yet run against live Ollama.
- 2026-12-06: Phase 2 done. Also fixed a Phase 1 gap: failed triage (Ollama/parse error) is no longer saved as AUTO_REJECTED; it is retried. NOT yet verified against a live Ollama/qwen2.5:7b run.
- 2026-12-06: Plan created.
- 2026-12-06: Phase 0 code and Phase 1 implemented; compiles, new unit tests pass. Not committed. Owner must still rotate the Gmail password, invalidate the LinkedIn session, and decide on history purge (repo has remote `origin`).
