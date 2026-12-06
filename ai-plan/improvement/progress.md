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
- [ ] 2.1 Measure prompt tokens vs `num-ctx`; shrink prompt
- [ ] 2.2 Static-prefix prompt order + `keep_alive`
- [ ] 2.3 Structured output
- [ ] 2.4 Java-computed score
- [ ] 2.5 Split `TriageAgent`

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
- 2026-12-06: Plan created.
- 2026-12-06: Phase 0 code and Phase 1 implemented; compiles, new unit tests pass. Not committed. Owner must still rotate the Gmail password, invalidate the LinkedIn session, and decide on history purge (repo has remote `origin`).
