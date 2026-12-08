package com.localjobagent.service;

import com.localjobagent.repository.JobApplicationRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDate;

/** Loads the slim per-job rows and computes {@link JobStats}. */
@Service
public class StatsService {

    private final JobApplicationRepository repository;

    public StatsService(JobApplicationRepository repository) {
        this.repository = repository;
    }

    public JobStats compute() {
        return JobStats.from(repository.findStatsRows(), LocalDate.now());
    }
}
