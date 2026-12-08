package com.localjobagent.entity;

/**
 * Outcome of one step (PDF compile or email) of delivering an approved job's resume.
 * A null value on the job means the step was never requested.
 */
public enum DeliveryStatus {
    PENDING,   // queued or running in the background
    OK,        // PDF compiled / email sent
    FAILED,    // see JobApplication.deliveryError; can be retried
    SKIPPED    // not attempted because an earlier step failed
}
