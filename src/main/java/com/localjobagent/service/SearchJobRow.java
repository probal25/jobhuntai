package com.localjobagent.service;

import com.localjobagent.entity.ApplicationStatus;

/** One stored job of a saved search, as read for {@link SearchYield} (JPQL constructor projection). */
public record SearchJobRow(Long searchId, ApplicationStatus status, int matchScore, boolean preFiltered) {}
