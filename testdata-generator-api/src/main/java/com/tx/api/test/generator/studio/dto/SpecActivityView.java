package com.tx.api.test.generator.studio.dto;

/**
 * Home page card details for one collection: case and environment counts, the newest run of any kind and the newest
 * plan run (Run plan or Run selected), each null when there is none. The card shows the plan run, so trying one case
 * doesn't replace it.
 */
public record SpecActivityView(
        String specId,
        int caseCount,
        int environmentCount,
        RunView lastRun,
        RunView lastPlanRun
) {
}
