package com.localjobagent.service;

import com.localjobagent.entity.ApplicationStatus;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What one saved search has brought in so far, from the stored jobs it found.
 *
 * @param found    jobs stored from this search
 * @param triaged  of those, jobs the LLM scored (pre-filter rejections excluded)
 * @param passed   jobs that passed triage (any status except auto-rejected)
 * @param applied  jobs applied to (applied, interviewing or offered)
 * @param avgScore average match score of the triaged jobs; null when none
 */
public record SearchYield(int found, int triaged, int passed, int applied, Double avgScore) {

    public static final SearchYield NONE = new SearchYield(0, 0, 0, 0, null);

    private static final Set<ApplicationStatus> APPLIED =
            EnumSet.of(ApplicationStatus.APPLIED, ApplicationStatus.INTERVIEWING, ApplicationStatus.OFFERED);

    public static Map<Long, SearchYield> from(List<SearchJobRow> rows) {
        Map<Long, int[]> acc = new HashMap<>();   // found, triaged, passed, applied, scoreSum
        for (SearchJobRow r : rows) {
            if (r.searchId() == null) continue;
            int[] a = acc.computeIfAbsent(r.searchId(), k -> new int[5]);
            a[0]++;
            if (!r.preFiltered()) {
                a[1]++;
                a[4] += r.matchScore();
            }
            if (r.status() != ApplicationStatus.AUTO_REJECTED) a[2]++;
            if (APPLIED.contains(r.status())) a[3]++;
        }
        Map<Long, SearchYield> out = new HashMap<>();
        acc.forEach((id, a) -> out.put(id, new SearchYield(a[0], a[1], a[2], a[3], a[1] == 0 ? null : (double) a[4] / a[1])));
        return out;
    }
}
