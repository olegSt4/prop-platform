package org.prop.stub.kubernetes;

import java.time.Clock;
import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class KubernetesHttpTest {

    private static final String CLUSTER = "/stub/v1/clusters/demo-cluster";
    private static final String ORDER = CLUSTER + "/deployments/shop/order-service";
    private static final String FIXTURES = "/stub/v1/fixtures";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private Clock clock;

    @BeforeEach
    void resetFixture() throws Exception {
        when(clock.instant()).thenReturn(Instant.parse("2026-06-01T12:00:00Z"));
        mvc.perform(post(FIXTURES + "/reset")).andExpect(status().isNoContent());
    }

    @Test
    void returnsAccessDiscoveryTopologyAndInitialState() throws Exception {
        mvc.perform(get(CLUSTER + "/access")).andExpect(status().isOk())
                .andExpect(content().json("{\"authorized\":true}"));
        mvc.perform(get(CLUSTER + "/deployments")).andExpect(status().isOk())
                .andExpect(content().json("""
                        [
                          {"namespace":"shop","deploymentName":"order-service","applicationName":"online-store","desiredReplicas":2,"readyReplicas":2},
                          {"namespace":"shop","deploymentName":"payment-service","applicationName":"online-store","desiredReplicas":1,"readyReplicas":1},
                          {"namespace":"shop","deploymentName":"inventory-service","applicationName":"online-store","desiredReplicas":2,"readyReplicas":2}
                        ]
                        """, org.springframework.test.json.JsonCompareMode.STRICT));
        mvc.perform(get(CLUSTER + "/topology")).andExpect(status().isOk())
                .andExpect(content().json("""
                        {"applicationName":"online-store","edges":[
                          {"sourceDeploymentName":"order-service","targetDeploymentName":"payment-service"},
                          {"sourceDeploymentName":"order-service","targetDeploymentName":"inventory-service"}
                        ]}
                        """, org.springframework.test.json.JsonCompareMode.STRICT));
        mvc.perform(get(ORDER)).andExpect(status().isOk()).andExpect(jsonPath("$.readyReplicas").value(2));
    }

    @Test
    void returnsProblemDetailsForDeniedUnknownAndInvalidRequests() throws Exception {
        mvc.perform(get("/stub/v1/clusters/demo-denied-cluster/access")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(get("/stub/v1/clusters/missing/access")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        mvc.perform(get(CLUSTER + "/deployments/unknown/order-service")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        mvc.perform(put(ORDER + "/replicas").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"desiredReplicas\":-1}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("about:blank"))
                .andExpect(jsonPath("$.title").value("Bad Request"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").isString())
                .andExpect(jsonPath("$.instance").value(ORDER + "/replicas"))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.correlationId").value(nullValue()));
        mvc.perform(put(ORDER + "/replicas").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"desiredReplicas\":2.5}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void updatesAbsoluteTargetAndSupportsFixtureConfigurationAndReset() throws Exception {
        mvc.perform(put(FIXTURES).contentType(MediaType.APPLICATION_JSON).content("""
                {"clusterRef":"demo-cluster","namespace":"shop","deploymentName":"order-service",
                 "desiredReplicas":3,"readyReplicas":1,"readinessDelaySeconds":0,"failReadiness":false}
                """)).andExpect(status().isNoContent());
        mvc.perform(get(ORDER)).andExpect(jsonPath("$.desiredReplicas").value(3))
                .andExpect(jsonPath("$.readyReplicas").value(1));
        mvc.perform(put(ORDER + "/replicas").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"desiredReplicas\":0}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.desiredReplicas").value(0))
                .andExpect(jsonPath("$.readyReplicas").value(0));
        mvc.perform(post(FIXTURES + "/reset")).andExpect(status().isNoContent());
        mvc.perform(get(ORDER)).andExpect(jsonPath("$.desiredReplicas").value(2))
                .andExpect(jsonPath("$.readyReplicas").value(2));
    }

    @Test
    void exposesOpenApiAndSwaggerUi() throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/stub/v1/clusters/{clusterRef}/deployments/{namespace}/{name}/replicas'].put").exists());
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
    }
}
