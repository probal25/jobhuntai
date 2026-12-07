package com.localjobagent.workflow;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Runs the pipeline on a cron schedule. Only active when {@code job.workflow.auto-run=true}.
 * Default: twice a day. Be conservative: every run opens LinkedIn pages with your session.
 */
@Component
@ConditionalOnProperty(name = "job.workflow.auto-run", havingValue = "true")
public class WorkflowScheduler {

    private static final Logger log = LoggerFactory.getLogger(WorkflowScheduler.class);

    private final JobWorkflowOrchestrator orchestrator;

    public WorkflowScheduler(JobWorkflowOrchestrator orchestrator) {
        this.orchestrator = orchestrator;
    }

    @Scheduled(cron = "${job.workflow.cron:0 0 8,18 * * *}")
    public void scheduledRun() {
        log.info("Cron trigger fired - starting scheduled workflow run");
        log.info(orchestrator.runWorkflow());
    }
}
