# LocalJobAgent

A 100% local agentic job-hunting workflow built with **Spring Boot**, **Spring AI**, **Ollama**, **Playwright**, and **Jsoup**. This system automates the entire job application pipeline from scraping to resume tailoring and PDF generation.

---

## 🏗️ System Architecture

```
┌─────────────┐     ┌─────────────┐     ┌──────────────────┐     ┌──────────┐
│  Job        │────>│   Triage    │────>│ Resume Adapter   │────>│ PDF     │
│  Scraper    │     │   Agent     │     │   Agent          │     │ Gen     │
└─────────────┘     └─────────────┘     └──────────────────┘     └──────────┘
      ↓                      ↓                    ↓                  ↓
 Ollama LLM              Ollama LLM           Ollama LLM         pdflatex
 (local model)          (local model)        (local model)      (local)
      ↓                      ↓                    ↓                  ↓
    ┌──────────┐     ┌──────────┐     ┌──────────────────┐     ┌─────────┐
│  Job Scraper │     │   Score   │     │ Tailored Resume  │     │PDF File│
│  Playwright  │     │  Agent    │     │  (LaTeX)        │     │ Generator│
│  Jsoup        │     │   Agent   │     │                 │     │ Service │
└──────────────┘     └──────────┘     └──────────────────┘     └─────────┘
      │                      │                    │                  │
      └──────────────────────┘                    └─────────────────┘
                         ↓
                 ┌──────────────┐
                 │  MySQL (JPA) │
                 │   (JPA)       │
                 └──────────────┘
```

---

## 🔄 Multi-Agent Workflow Pipeline

### **Agent 1: Job Scraper** (`JobScraperService`)

**Technology Stack:**
- **Playwright** - Headless browser automation for JS-heavy sites (LinkedIn, Indeed)
- **Jsoup** - HTML parsing and extraction
- **Spring Boot** - Request orchestration

**Which searches:** the enabled saved searches on the **Searches** page (table `saved_searches`).
Describe the job in plain language ("an AI job in Germany, my skills are Java, Spring Boot, RAG"); the
local model extracts roles, skills, locations and filters (`SearchIntentParser`), `SearchPlanner` turns
that into at most 8 LinkedIn queries (one per location and role, role AND up to 2 skills), and you
review and edit them before choosing **Save** or **Save and run**. URLs are built in Java (`SearchQuery`),
never by the model. On first start the URLs in `job.scraper.endpoint-list` are imported once; after that
the database is the only source. A run with no enabled search stops at once with a message.

**Per-search results:** each job remembers the saved search that found it (the first one, if several
did), and each search keeps its last visit: results on the page, how many were new, and how the visit
ended (checked, no results, stopped at the per-run limit, not reached, login wall). The Searches page
shows this with all-time figures (found, passed triage, applied, average score), can sort by usefulness,
and notes searches with nothing new in 3 runs in a row or 5 scored jobs with none passing triage. Runs
rotate their starting search, so `job.scraper.max-new-jobs-per-run` does not always cut the same ones.

**Capabilities:**
- Bypass LinkedIn login walls using injected session cookies
- Navigate job boards as authenticated users
- Extract job postings with title, company, description, and direct links
- Handle JavaScript-rendered content
- Rate-limit requests (randomized delays between scrapes)

**Flow:**
1. Initialize one headless Chromium context (images, media and fonts blocked for speed).
2. Load session cookies from `config/linkedin-cookies.json` (warns when `li_at` has expired).
3. For each search URL, wait for the job cards. If the browser was redirected to a login wall, **abort the run** and report that the cookies expired, instead of hammering the site.
4. Extract cards with the selectors of the matching site (`job.scraper.sites[*]` overrides, flat selectors as defaults).
5. Skip links already in the database or seen this run, **before** opening them.
6. Open each new job's own page to read the full description (cards only carry a snippet), with randomized delays.
7. Stream each finished job to the workflow, so triage and tailoring run while scraping continues (capped by `job.scraper.max-new-jobs-per-run`).

---

### **Agent 2: Triage Agent** (`TriageAgent`)

**Technology Stack:**
- **Ollama LLM** (local model, e.g., `llama3`)
- **Spring AI** - LLM orchestration layer
- **Jackson** - JSON parsing and serialization

**Purpose:** Evaluate scraped jobs against the candidate's master resume using a local LLM.

**Evaluation Criteria:**

| Criterion | Weight | Description |
|-----------|--------|-------------|
| Technical Skills | 35 pts | Mandatory vs preferred tech stack matching |
| Engineering Responsibility | 25 pts | Domain knowledge and ownership alignment |
| Seniority & Experience | 15 pts | Match against candidate's experience level |
| Domain & Industry | 10 pts | Fintech, payment systems, distributed systems |
| Preferred Skills | 10 pts | Optional tech stack overlap |
| Resume Evidence | 5 pts | Quality and clarity of claims |

**Scoring Threshold:**
- **Match:** Score > 60% with location/visa/seniority eligibility
- **Skip:** Score ≤ 60% or any disqualifying factor

**Eligibility Checks:**

| Check | Status Options | Required for Match |
|-------|----------------|-------------------|
| Location | ELIGIBLE, INELIGIBLE, UNKNOWN | Must be ELIGIBLE |
| Visa Sponsorship | CONFIRMED, POSSIBLE, UNKNOWN, NOT_AVAILABLE | CONFIRMED/POSSIBLE or UNKNOWN |
| Seniority | STRONG, GOOD, POSSIBLE, MISMATCH | STRONG/GOOD/POSSIBLE |

**How it works:** the LLM only extracts facts (eligibility statuses, six component scores, skills, reasoning) as schema-constrained JSON (`TriageAssessment`). Java sums the score, decides `match` and sets the recommendation (`TriageDecision`). The prompt lives in `src/main/resources/prompts/triage-system.txt`; the resume is sent as compact plain text. If triage itself fails (Ollama/parse error) the job is not saved and is retried on the next run.

**Output Format (final result):**

```json
{
  "match": true,
  "score": 85,
  "locationStatus": "ELIGIBLE",
  "visaStatus": "CONFIRMED",
  "seniorityStatus": "STRONG",
  "technicalScore": 30,
  "reasoning": "Strong backend engineering experience with relevant distributed systems."
}
```

---

### **Agent 3: Resume Adapter Agent** (`ResumeAdapterAgent`)

**Technology Stack:**
- **Ollama LLM** (local model)
- **Spring AI** - Prompt engineering and output formatting

**Purpose:** Take a job that passed triage and rewrite the Master Resume into a tailored LaTeX version.

**How it works:**

1. `MasterResumeDocument` parses `master-resume.tex` and locates the summary and each experience entry's bullets.
2. The LLM returns schema-constrained JSON (`TailoredResume`): a reworded summary plus, per entry, which original bullets to keep (`sourceIndex`), in what order, and their new wording. It never writes LaTeX.
3. `ResumeFactGuard` rejects any text containing technology-like terms or numbers that do not appear in the master resume. A rejected bullet falls back to the original bullet; a rejected summary falls back to the original.
4. Accepted text is LaTeX-escaped and spliced into the master template. Titles, employers, dates, skills and education are never touched.
5. The result is a complete `.tex` document, stored in `JobApplication.tailoredResume`.

Prompt: `src/main/resources/prompts/resume-tailor-system.txt`.

---

### **PDF Generator Service** (`PdfGeneratorService`)

**Technology Stack:**
- **LaTeX (pdflatex)** - Professional document generation
- **Java ProcessBuilder** - Shell command execution

**Workflow:**
1. Take the complete tailored `.tex` from the Resume Adapter (rows saved by older versions that are not a full document fall back to the master resume).
2. Compile once in an isolated temp directory with `pdflatex -halt-on-error -no-shell-escape`, with a timeout (`app.latex.timeout-seconds`, default 60).
3. Keep the PDF only if the compile succeeded and produced a non-empty file; copy it to `generated_resumes/`.
4. Delete the temp directory.

`pdflatex` is found at `app.latex.pdflatex-path` (default `/Library/TeX/texbin/pdflatex`), falling back to `pdflatex` on the PATH.

---

## 📊 Data Persistence (JPA/MySQL)

| Entity | Description | Field | Type |
|--------|-------------|-------|------|
| JobApplication | Scraped job with pipeline results | id | @Id, @GeneratedValue(IDENTITY) |
| | | title | String | NOT NULL |
| | | company | String | NOT NULL |
| | | description | String (8000 chars) | |
| | | link | String (768 chars) | UNIQUE, NOT NULL |
| | | matchScore | int | 0-100 from Triage Agent |
| | | triageReasoning | Text | From Triage Agent |
| | | triageBreakdown | Text (JSON) | Six component scores, location/visa/seniority checks, skills, red flags, recommendation (V4; null for older rows and pre-filter rejections) |
| | | tailoredResume | LongText | Tailored LaTeX from Adapter Agent |
| | | status | ApplicationStatus ENUM | PENDING_REVIEW/APPROVED/APPLIED/INTERVIEWING/OFFERED/REJECTED/AUTO_REJECTED |
| | | previousStatus | ApplicationStatus | Restored by the one-step undo (V3) |
| | | pdfStatus / emailStatus | DeliveryStatus | PENDING/OK/FAILED/SKIPPED, outcome of the background delivery after approve (V3) |
| | | pdfPath / deliveryError / deliveredAt | | Compiled PDF, failure reason, finish time (V3) |
| | | deliveryAttempt | int | Increases on every approve/retry; stale background results are discarded (V3) |

**Indexes:**
- `idx_status` - Status column
- `idx_link` - UNIQUE index on the job link (de-duplication). It is the only unique key on that column; do not drop it.

---

## 🛠️ Technologies Used

| Component | Technology | Version | Purpose |
|-----------|------------|---------|---------|
| **Framework** | Spring Boot | 3.4.12 | REST APIs, Web services |
| **AI Orchestration** | Spring AI | 1.0.0 | LLM integration layer |
| **Local Model** | Ollama | n/a | Local llama3 inference |
| **Browser Automation** | Playwright | 1.49.0 | JS-heavy site scraping |
| **HTML Parsing** | Jsoup | 1.17.2 | Server-side HTML extraction |
| **Database** | MySQL | n/a | JPA storage |
| **Template Engine** | Thymeleaf | n/a | Dashboard rendering |
| **Mail** | Spring Mail | n/a | Resume notification emails |
| **Validation** | Bean Validation | n/a | @Valid, @NotNull annotations |

---

## 🚀 Project Flow Overview

```
1. TRIGGER
   → Dashboard button, or cron when job.workflow.auto-run=true
   → Only one run at a time
   ↓
2. JOB SCRAPING (Playwright + Jsoup)
   → Scrapes jobs from configured endpoints
   → Uses session cookies to bypass auth walls
   → Stores in memory
   → Normalizes links (LinkedIn job ID)
   ↓
3. DE-DUPLICATION + PRE-FILTER
   → Skip if the normalized link already exists (any status)
   → Reject junior/intern-type titles without calling the LLM
   ↓
4. TRIAGE EVALUATION (Local LLM)
   → Feed master resume + scraped job to Ollama
   → Evaluate across 6 weighted criteria
   → Return structured JSON with scores
   → Java enforces eligibility rules on match decision
   ↓
5. JOB DECISION
   → Score > 60 AND eligible = PASS to Adapter Agent
   → Otherwise: SKIP (log reason)
   ↓
6. RESUME TAILORING (Local LLM)
   → Input: Tailored job + triage reasoning
   → Output: LaTeX resume format
   → Post-process for LaTeX compatibility
   ↓
7. PERSISTENCE
   → Create JobApplication entity
   → Set all pipeline outputs as fields
   → Save to MySQL (rejected jobs are saved as AUTO_REJECTED)
   ↓
8. HUMAN REVIEW (dashboard)
   → Approve returns at once; ApprovalService compiles the PDF and emails it on a background thread
   → PDF and email outcome are stored per job and shown in the detail pane, with Retry on failure
   → Download the PDF from the job; Undo (U) reverts the last approve / reject / move
   → Each job shows its score breakdown and a "Changes" diff of the tailored resume against the master
   → The list can be searched (/), sorted (best match, newest, company) and filtered by minimum score
   → Stats page: pipeline funnel, jobs per week, score distribution, component averages, top missing/matched skills
   → Searches page: plain-language request → reviewed LinkedIn searches; enable, disable, delete;
     per-search results (last visit, all-time found / passed triage / applied), sort by usefulness
   → Each job shows which saved search found it
   → Settings page: target countries, excluded title keywords, parallel LLM workers (not while a run is active)
   ↓
9. PDF GENERATION (pdflatex)
   → Compile once in a temp directory (timeout, -halt-on-error, -no-shell-escape)
   → Store PDF in generated_resumes/
```

Undoing an approve deletes the generated PDF, but an email that was already sent cannot be recalled.
A restart marks deliveries that were still running as failed, so they can be retried.

---

## 📁 Project Structure

```
local-job-agent/
├── src/
│   ├── main/
│   │   ├── java/com/localjobagent/
│   │   │   ├── entity/        # JPA entities (JobApplication, ApplicationStatus)
│   │   │   ├── repository/     # Spring Data JPA repositories
│   │   │   ├── service/        # Business logic services (Agents & helpers)
│   │   │   └── workflow/       # Pipeline orchestration
│   │   │   └── controller/     # REST API endpoints
│   │   │   └── resources/      # Master resume template, cookies config
│   │   └── test/               # Unit tests
│   └── test/                   # Test resources
├── ai-plan/                    # Agent planning configs
├── ai-summary/                 # AI summaries
├── ai-task/                    # Task definitions
├── generated_resumes/          # Output PDFs (ignored by git)
├── target/                     # Build artifacts (ignored by git)
├── pom.xml                    # Maven build configuration
└── README.md                  # This file
```

---

## 🔧 Configuration Requirements

### Prerequisites

1. **Java 17+** - Required for Spring Boot 3.x
   ```bash
   java -version
   ```

2. **Ollama Server** - Local LLM inference
   ```bash
   ollama serve
   ollama pull llama3
   ```

3. **Playwright** - Bundled as a Maven dependency; Chromium is downloaded automatically on first run (no separate install).

4. **TeX Distribution** - PDF generation
   ```bash
   # macOS
   brew install --quiet texlive
   
   # Ubuntu/Debian
   sudo apt-get install texlive-latex-base texlive-latex-extra
   ```

### Application Configuration (`application.properties`)

```properties
# Ollama Model Configuration
spring.ai.ollama.model=qwen2.5:7b

# Scraper Configuration
# Imported once into saved_searches on first start; afterwards manage searches on the Searches page
job.scraper.endpoint-list=<TARGET_URLS>
job.scraper.container-selector=.job-card-container, .base-card
job.scraper.title-selector=.base-search-card__title, h3
job.scraper.description-selector=.base-search-card__description
job.scraper.link-selector=a[href*='/jobs/view/']
job.scraper.cookies-path=config/linkedin-cookies.json   # gitignored
job.scraper.fetch-details=true          # open each job page for the full description
job.scraper.max-new-jobs-per-run=40
# job.scraper.sites[0].host-contains=indeed.   # per-site selector overrides

# Pipeline
job.workflow.llm-parallelism=2          # match OLLAMA_NUM_PARALLEL
job.workflow.auto-run=false             # true enables the cron below
job.workflow.cron=0 0 8,18 * * *

# Pre-filter (optional): titles containing these are rejected before the LLM
job.filter.exclude-title-keywords=intern,junior,trainee,working student

# triage.target-countries, job.filter.exclude-title-keywords and job.workflow.llm-parallelism
# can also be changed on the dashboard's Settings page (stored in the app_settings table,
# Flyway V5). Those values win over this file until "Reset to defaults".

# DB Configuration (MySQL)
spring.datasource.url=jdbc:mysql://localhost:3306/jobagent?createDatabaseIfNotExist=true
# Secrets come from env vars MAIL_USERNAME, MAIL_PASSWORD, DB_USERNAME, DB_PASSWORD
# or from a gitignored application-local.properties

# Server Configuration
server.port=8080
```

---

## 🎯 Key Technical Highlights

### **Local LLM Integration**
- No cloud API keys or external dependencies
- Runs entirely on-premise with local Ollama instance
- Private resume processing (no data leakage)

### **Hybrid Scrape Approach**
- Playwright for complex JavaScript sites (LinkedIn)
- Jsoup for simple static pages (Indeed, Monster)
- Session cookie injection for authenticated access

### **Deterministic Scoring**
- LLM provides scores; Java enforces rules
- Prevents hallucinated matches
- Transparent audit trail with reasoning strings

### **LaTeX Pipeline**
- Master template ensures consistent formatting
- Content injection preserves structure
- Post-processing handles AI output artifacts

---

## 📚 Files Referenced

| File | Purpose |
|------|---------|
| `JobWorkflowOrchestrator.java` | Main pipeline coordinator |
| `TriageAgent.java` | LLM-based job evaluation with scoring logic |
| `ResumeAdapterAgent.java` | Tailores resume to specific job requirements |
| `PdfGeneratorService.java` | Compiles LaTeX templates to PDF |
| `ApprovalService.java` | Approve / reject / undo, background PDF + email delivery and retry |
| `ResumeDiff.java` | Line and word diff of the tailored resume against the master |
| `ListView.java` | Dashboard search, sort and minimum-score filter |
| `SettingsService.java` | Settings from application.properties, overridden from the Settings page |
| `JobStats.java` | Figures for the Stats page |
| `SavedSearchService.java` | Saved LinkedIn searches; one-time import of `job.scraper.endpoint-list`; run order (rotation) and visit results |
| `SearchRow.java` / `SearchYield.java` | Per-search results, notes and usefulness sort for the Searches page |
| `SearchIntentParser.java` / `SearchPlanner.java` / `SearchQuery.java` | Plain-language request → intent (Ollama) → queries → LinkedIn URL |
| `JobScraperService.java` | Scrapes jobs using Playwright/Jsoup |
| `master-resume.tex` | Master resume template for content injection |
| `config/linkedin-cookies.json` | Session cookies for LinkedIn scraping (gitignored; see `.example.json`) |
| `JobPreFilter.java` | Rule-based rejection before the LLM |
| `LinkNormalizer.java` | Stable job-link keys for de-duplication |

---

## 🔐 Privacy & Security Notes

- **No cloud LLM calls** - All inference runs locally on Ollama
- **No external API keys** - Pure local deployment
- **Session cookies** - Loaded from local, gitignored `config/linkedin-cookies.json` (never sent externally)
- **PDF output location** - Stored in `generated_resumes/` directory

---

## 🤖 Deployment Options

### Run
```bash
mvn spring-boot:run
# Runs on http://localhost:8080
```

Requires MySQL. The schema is managed by Flyway (`src/main/resources/db/migration`); Hibernate only validates it (`ddl-auto=validate`). On first start, a database created by an older version is baselined at V1 and receives the later migrations automatically (V2 turns the `status` ENUM into `VARCHAR(32)` so new statuses such as `AUTO_REJECTED` can be saved).

---

## 📄 License & Attribution

Co-Authored-By: Claude Code <noreply@anthropic.com>
