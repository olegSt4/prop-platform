package org.prop.infrastructure.api;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.prop.infrastructure.application.InfrastructureService;
import org.prop.infrastructure.application.ServiceProblem;
import org.prop.infrastructure.domain.Registration.Cluster;
import org.prop.infrastructure.domain.Registration.Identity;
import org.prop.infrastructure.domain.Registration.ReplicaState;
import org.prop.infrastructure.domain.Registration.Workload;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(InfrastructureController.class)
class InfrastructureHttpTest {

    @Autowired MockMvc mvc;
    @MockitoBean InfrastructureService service;

    @Test
    void registersClusterAndMapsItsPublicDto() throws Exception {
        UUID id = UUID.randomUUID();
        when(service.register("demo", "Demo")).thenReturn(new Cluster(id, "demo", "Demo"));
        mvc.perform(post("/api/v1/clusters").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clusterRef\":\"demo\",\"name\":\"Demo\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.clusterId").value(id.toString()))
                .andExpect(jsonPath("$.clusterRef").value("demo")).andExpect(jsonPath("$.name").value("Demo"));
    }

    @Test
    void mapsScopedWorkloadFilterAndLiveState() throws Exception {
        UUID clusterId = UUID.randomUUID(), appId = UUID.randomUUID(), workloadId = UUID.randomUUID();
        when(service.workloads(clusterId, appId)).thenReturn(List.of(new Workload(
                new Identity(workloadId, clusterId, appId, "shop", "order-service", "demo"),
                true, new ReplicaState(5, 2))));
        mvc.perform(get("/api/v1/workloads").param("clusterId", clusterId.toString())
                        .param("applicationId", appId.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].identity.workloadId").value(workloadId.toString()))
                .andExpect(jsonPath("$[0].authorized").value(true))
                .andExpect(jsonPath("$[0].state.desiredReplicas").value(5))
                .andExpect(jsonPath("$[0].state.readyReplicas").value(2));
    }

    @Test
    void rejectsInvalidUuidAndBlankRegistration() throws Exception {
        mvc.perform(get("/api/v1/workloads/nope")).andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.correlationId").value(nullValue()));
        mvc.perform(post("/api/v1/clusters").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clusterRef\":\"\",\"name\":\"Demo\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void mapsUnknownResourceToProblemDetails() throws Exception {
        UUID id = UUID.randomUUID();
        when(service.topology(id)).thenThrow(new ServiceProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "Application was not found."));
        mvc.perform(get("/api/v1/applications/{id}/topology", id)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("about:blank")).andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }
}
