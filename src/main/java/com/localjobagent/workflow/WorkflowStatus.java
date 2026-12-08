package com.localjobagent.workflow;

import java.time.Instant;

/**
 * Snapshot of the workflow for the dashboard ({@code GET /status}).
 *
 * @param running   whether a run is active
 * @param phase     IDLE, SCRAPING (scraper still producing) or PROCESSING (scraper done, workers finishing)
 * @param current   live counters of the active run, null when idle
 * @param lastRun   result of the most recent finished run since startup, null if none
 */
public record WorkflowStatus(boolean running, String phase, Progress current, LastRun lastRun) {

    /** Live counters. {@code processed} counts jobs that finished triage/tailoring (any outcome). */
    public record Progress(Instant startedAt, int scraped, int processed, int saved, int preFiltered,
                           int belowThreshold, int duplicates, int failed) {}

    /** Outcome of a finished run. {@code error} is set when the run aborted. */
    public record LastRun(Instant startedAt, Instant finishedAt, int saved, int failed, String summary, String error) {}
}
