package com.localjobagent.service;

import com.localjobagent.entity.ApplicationStatus;
import com.localjobagent.entity.TriageBreakdown;

import java.time.LocalDateTime;

/** The few columns the stats page needs per job (no description or resume). */
public record StatsRow(ApplicationStatus status, int matchScore, LocalDateTime createdAt,
                       TriageBreakdown breakdown, boolean preFiltered) {}
