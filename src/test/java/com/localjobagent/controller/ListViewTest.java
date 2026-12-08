package com.localjobagent.controller;

import com.localjobagent.entity.ApplicationStatus;
import com.localjobagent.entity.JobApplication;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;

import static org.junit.jupiter.api.Assertions.*;

class ListViewTest {

    @Test
    void normalisesInput() {
        ListView v = new ListView("  ", "bogus", -5);
        assertNull(v.q());
        assertEquals("score", v.sort());
        assertNull(v.min());
        assertFalse(v.isFiltered());
        assertEquals(100, new ListView(null, null, 300).min());
    }

    @Test
    void searchNeedsEveryWordAnywhereIgnoringCase() {
        JobApplication j = new JobApplication("Senior Java Engineer", "Acme GmbH", "We use Kafka and Spring", "x");
        j.setMatchScore(75);
        assertTrue(new ListView("java kafka", null, null).matches(j));
        assertTrue(new ListView("ACME", null, null).matches(j));
        assertFalse(new ListView("java golang", null, null).matches(j));
        assertTrue(new ListView(null, null, 70).matches(j));
        assertFalse(new ListView(null, null, 80).matches(j));
    }

    @Test
    void sortOrders() {
        assertEquals(Sort.Direction.DESC, new ListView(null, null, null).toSort().getOrderFor("matchScore").getDirection());
        assertNotNull(new ListView(null, "newest", null).toSort().getOrderFor("createdAt"));
        assertEquals(Sort.Direction.ASC, new ListView(null, "company", null).toSort().getOrderFor("company").getDirection());
    }

    @Test
    void urlsKeepOnlyNonDefaultParamsAndAreEncoded() {
        assertEquals("/?status=APPLIED", ListView.defaults().url(ApplicationStatus.APPLIED, null));
        ListView v = new ListView("c++ & go", "newest", 70);
        assertEquals("/?status=APPROVED&id=4&q=c%2B%2B+%26+go&sort=newest&min=70",
                v.url(ApplicationStatus.APPROVED, 4L));
        assertEquals("/?status=APPROVED&sort=newest", v.clearedUrl(ApplicationStatus.APPROVED));
        assertEquals("/", ListView.defaults().url(null, null));
    }
}
