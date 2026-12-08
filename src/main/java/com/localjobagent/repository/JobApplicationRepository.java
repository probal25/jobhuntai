package com.localjobagent.repository;

import com.localjobagent.entity.ApplicationStatus;
import com.localjobagent.entity.DeliveryStatus;
import com.localjobagent.entity.JobApplication;
import com.localjobagent.service.SearchJobRow;
import com.localjobagent.service.StatsRow;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Spring Data JPA repository. Implementation is generated at runtime.
 */
@Repository
public interface JobApplicationRepository extends JpaRepository<JobApplication, Long> {

    /** Dashboard list for one status tab, in the order the user picked (see ListView). */
    List<JobApplication> findByStatus(ApplicationStatus status, Sort sort);

    /** De-duplication guard: skip jobs we have already stored. */
    boolean existsByLink(String link);

    long countByStatus(ApplicationStatus status);

    /** One slim row per job for the stats page. Pre-filter rejections are recognised by their reason text. */
    @Query("""
            select new com.localjobagent.service.StatsRow(j.status, j.matchScore, j.createdAt, j.triageBreakdown,
                   case when j.triageReasoning like 'Pre-filter:%' then true else false end)
              from JobApplication j""")
    List<StatsRow> findStatsRows();

    /** Jobs found by saved searches, for the per-search results on the Searches page. */
    @Query("select new com.localjobagent.service.SearchJobRow(j.savedSearchId, j.status, j.matchScore, "
            + "case when j.triageReasoning like 'Pre-filter:%' then true else false end) "
            + "from JobApplication j where j.savedSearchId is not null")
    List<SearchJobRow> findSearchJobRows();

    /** Deliveries left PENDING by a shutdown (startup recovery). */
    List<JobApplication> findByPdfStatusOrEmailStatus(DeliveryStatus pdfStatus, DeliveryStatus emailStatus);

    /**
     * Writes a background delivery result, but only if the job is still on the attempt the task was
     * started for and the delivery was not cleared by an undo in the meantime.
     *
     * @return 1 if written, 0 if the result is stale and was discarded
     */
    @Modifying
    @Transactional
    @Query("""
            update JobApplication j
               set j.pdfStatus = :pdfStatus, j.pdfPath = :pdfPath, j.emailStatus = :emailStatus,
                   j.deliveryError = :error, j.deliveredAt = :at
             where j.id = :id and j.deliveryAttempt = :attempt and j.pdfStatus is not null""")
    int recordDelivery(@Param("id") Long id,
                       @Param("attempt") int attempt,
                       @Param("pdfStatus") DeliveryStatus pdfStatus,
                       @Param("pdfPath") String pdfPath,
                       @Param("emailStatus") DeliveryStatus emailStatus,
                       @Param("error") String error,
                       @Param("at") LocalDateTime at);
}
