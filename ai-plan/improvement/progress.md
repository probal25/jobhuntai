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
- [ ] 3.1 JSON edits from LLM
- [ ] 3.2 Java injection with escaping
- [ ] 3.3 Fact validator
- [ ] 3.4 PdfGeneratorService hardening

## Phase 4: Throughput and scraping
- [ ] 4.1 Parallel pipeline
- [ ] 4.2 Scraper performance and cookie detection
- [ ] 4.3 Per-site scraper config
- [ ] 4.4 Enable scheduler

## Phase 5: Hygiene
- [ ] 5.1 Flyway, drop `idx_link`
- [~] 5.2 Tests (started: LinkNormalizer + JobPreFilter)
- [ ] 5.3 Run metrics

## Log
- 2026-12-06: Phase 2 done. Also fixed a Phase 1 gap: failed triage (Ollama/parse error) is no longer saved as AUTO_REJECTED; it is retried. NOT yet verified against a live Ollama/qwen2.5:7b run.
- 2026-12-06: Plan created.
- 2026-12-06: Phase 0 code and Phase 1 implemented; compiles, new unit tests pass. Not committed. Owner must still rotate the Gmail password, invalidate the LinkedIn session, and decide on history purge (repo has remote `origin`).
