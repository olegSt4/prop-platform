package org.prop.planning.api;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.prop.planning.application.DecisionEngine;
import org.prop.planning.persistence.PlanStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.*;
import static org.prop.planning.PlanningFixtures.*;
import static org.prop.planning.domain.PlanningTypes.Reason.STALE_FORECAST;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(PlanController.class)
class PlanHttpTest {

    @Autowired private MockMvc mvc;
    @MockitoBean private PlanStore plans;

    @Test
    void returnsPlanContractIncludingExplicitNulls() throws Exception {
        var forecast = forecast(450, NOW);
        var rejected = new DecisionEngine().reject(forecast, null, null, STALE_FORECAST, NOW);
        when(plans.get(rejected.planId())).thenReturn(Optional.of(rejected));
        mvc.perform(get("/api/v1/plans/{id}", rejected.planId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.forecast.forecastId").value(forecast.forecastId().toString()))
                .andExpect(jsonPath("$.correlationId").value(forecast.correlationId().toString()))
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.decision").value("NONE"))
                .andExpect(jsonPath("$.publicationState").value("NOT_SENT"))
                .andExpect(jsonPath("$.reason").value("STALE_FORECAST"))
                .andExpect(jsonPath("$.completedAt").value(NOW.toString()))
                .andExpect(jsonPath("$.warnings").isArray())
                .andExpect(jsonPath("$.policy").hasJsonPath())
                .andExpect(jsonPath("$.expectedState").hasJsonPath())
                .andExpect(jsonPath("$.targetReplicas").hasJsonPath())
                .andExpect(jsonPath("$.expiresAt").hasJsonPath());
    }

    @Test
    void forwardsBothFiltersAndReturnsMissingOrInvalidProblems() throws Exception {
        UUID correlationId = UUID.randomUUID();
        UUID workloadId = WORKLOAD.workloadId();
        when(plans.search(correlationId, workloadId)).thenReturn(List.of());
        mvc.perform(get("/api/v1/plans").param("correlationId", correlationId.toString())
                        .param("workloadId", workloadId.toString()))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
        verify(plans).search(correlationId, workloadId);
        mvc.perform(get("/api/v1/plans/{id}", UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.correlationId").hasJsonPath());
        mvc.perform(get("/api/v1/plans").param("workloadId", "invalid"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }
}
