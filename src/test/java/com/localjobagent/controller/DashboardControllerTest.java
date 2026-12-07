package com.localjobagent.controller;

import com.localjobagent.entity.ApplicationStatus;
import com.localjobagent.entity.JobApplication;
import com.localjobagent.repository.JobApplicationRepository;
import com.localjobagent.service.EmailService;
import com.localjobagent.service.PdfGeneratorService;
import com.localjobagent.workflow.JobWorkflowOrchestrator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;

@WebMvcTest(DashboardController.class)
class DashboardControllerTest {

    @Autowired MockMvc mvc;
    @MockBean JobApplicationRepository repository;
    @MockBean JobWorkflowOrchestrator orchestrator;
    @MockBean PdfGeneratorService pdf;
    @MockBean EmailService email;

    @Test
    void everyStatusHasItsOwnTabWithItsOwnCount() throws Exception {
        when(repository.findByStatusOrderByMatchScoreDesc(ApplicationStatus.APPLIED)).thenReturn(List.of());
        when(repository.countByStatus(ApplicationStatus.PENDING_REVIEW)).thenReturn(11L);
        when(repository.countByStatus(ApplicationStatus.APPLIED)).thenReturn(7L);
        when(repository.countByStatus(ApplicationStatus.OFFERED)).thenReturn(2L);
        when(repository.countByStatus(ApplicationStatus.AUTO_REJECTED)).thenReturn(93L);

        mvc.perform(get("/").param("status", "APPLIED"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("status=AUTO_REJECTED")))
                .andExpect(content().string(containsString("status=OFFERED")))
                .andExpect(content().string(containsString("Auto-rejected")))
                .andExpect(content().string(containsString(">93<")))
                .andExpect(content().string(containsString(">11<")))
                .andExpect(content().string(containsString(">7<")))
                // the displayed list is empty, so the count must NOT come from the list size
                .andExpect(content().string(not(containsString("H2"))))
                .andExpect(content().string(containsString("/vendor/tailwind-play.js")));
    }

    @Test
    void autoRejectedCardRendersWithoutResumePanel() throws Exception {
        JobApplication job = new JobApplication();
        job.setTitle("Staff Engineer");
        job.setCompany("Acme");
        job.setLink("https://x/1");
        job.setMatchScore(20);
        job.setStatus(ApplicationStatus.AUTO_REJECTED);
        job.setDescription("desc");
        when(repository.findByStatusOrderByMatchScoreDesc(ApplicationStatus.AUTO_REJECTED)).thenReturn(List.of(job));

        mvc.perform(get("/").param("status", "AUTO_REJECTED"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Rejected automatically")))
                .andExpect(content().string(not(containsString("Tailored Resume"))));
    }
}
