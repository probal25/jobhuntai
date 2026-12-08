package com.localjobagent.entity;

/** How the scraper's visit to one saved search ended in a run. */
public enum VisitOutcome {
    /** Results page read to the end. */
    OK("Checked"),
    /** The page loaded but showed no job cards. */
    NO_CARDS("No results"),
    /** Stopped part-way: the run reached job.scraper.max-new-jobs-per-run. */
    CUT_SHORT("Stopped at the per-run limit"),
    /** Not visited: the run's limit was reached, or it stopped at a login wall, before this search. */
    NOT_VISITED("Not reached"),
    /** LinkedIn showed a login wall instead of results (cookies expired). */
    LOGIN_WALL("Login wall"),
    /** The page failed to load or parse. */
    FAILED("Failed");

    private final String label;

    VisitOutcome(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** True when the results were read, so the counts mean something. */
    public boolean lookedAtResults() {
        return this == OK || this == NO_CARDS || this == CUT_SHORT;
    }
}
