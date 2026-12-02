package org.prop.execution.api;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.prop.execution.persistence.OperationStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.*;
import static org.prop.execution.ExecutionFixtures.*;
import static org.prop.execution.domain.ExecutionTypes.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(OperationsController.class)
class OperationHttpTest {

    @Autowired private MockMvc mvc;
    @MockitoBean private OperationStore store;

    @Test
    void returnsApprovedOperationFieldsAndExplicitNulls() throws Exception {
        var operation = new Operation(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), WORKLOAD, 5, Status.ACTIVE,
                null, null, NOW, null);
        when(store.get(operation.operationId())).thenReturn(Optional.of(operation));
        mvc.perform(get("/api/v1/operations/{id}", operation.operationId())).andExpect(status().isOk())
                .andExpect(jsonPath("$.operationId").value(operation.operationId().toString()))
                .andExpect(jsonPath("$.planId").value(operation.planId().toString()))
                .andExpect(jsonPath("$.correlationId").value(operation.correlationId().toString()))
                .andExpect(jsonPath("$.workload.workloadId").value(WORKLOAD.workloadId().toString()))
                .andExpect(jsonPath("$.targetReplicas").value(5))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.createdAt").value(NOW.toString()))
                .andExpect(jsonPath("$.completedAt").hasJsonPath())
                .andExpect(jsonPath("$.reason").hasJsonPath())
                .andExpect(jsonPath("$.observedState").hasJsonPath());
    }

    @Test
    void forwardsBothFiltersAndMapsErrorsToProblemDetails() throws Exception {
        UUID plan = UUID.randomUUID();
        UUID workload = WORKLOAD.workloadId();
        when(store.search(plan, workload)).thenReturn(List.of());
        mvc.perform(get("/api/v1/operations").param("planId", plan.toString()).param("workloadId", workload.toString()))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
        verify(store).search(plan, workload);
        mvc.perform(get("/api/v1/operations/{id}", UUID.randomUUID())).andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        mvc.perform(get("/api/v1/operations").param("planId", "invalid")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }
}
