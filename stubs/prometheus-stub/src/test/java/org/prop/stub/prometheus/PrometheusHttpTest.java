package org.prop.stub.prometheus;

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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class PrometheusHttpTest {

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
    void servesFiveAlignedSamplesByDefault() throws Exception {
        mvc.perform(metrics("order-service")).andExpect(status().isOk())
                .andExpect(jsonPath("$.samples.length()").value(5))
                .andExpect(jsonPath("$.samples[0].timestamp").value("2026-06-01T11:56:00Z"))
                .andExpect(jsonPath("$.samples[0].rps").value(200))
                .andExpect(jsonPath("$.samples[4].timestamp").value("2026-06-01T12:00:00Z"))
                .andExpect(jsonPath("$.samples[4].cpuPercent").value(70))
                .andExpect(jsonPath("$.samples[4].networkBytesPerSecond").value(18000));
    }

    @Test
    void servesLatestConfiguredSamplesWithStaleTimestampsAndResets() throws Exception {
        mvc.perform(put(FIXTURES).contentType(MediaType.APPLICATION_JSON).content("""
                {"clusterRef":"demo-cluster","namespace":"shop","deploymentName":"order-service",
                 "rps":[5,4,3],"cpuPercent":[10,20,30],"networkBytesPerSecond":[100,200,300],
                 "sampleAgeSeconds":61,"spacingSeconds":10}
                """)).andExpect(status().isNoContent());
        mvc.perform(metrics("order-service").param("sampleCount", "2")).andExpect(status().isOk())
                .andExpect(content().json("""
                        {"samples":[
                            {"timestamp":"2026-06-01T11:58:49Z","rps":4,"cpuPercent":20,"networkBytesPerSecond":200},
                            {"timestamp":"2026-06-01T11:58:59Z","rps":3,"cpuPercent":30,"networkBytesPerSecond":300}
                        ]}
                        """, org.springframework.test.json.JsonCompareMode.STRICT));
        mvc.perform(post(FIXTURES + "/reset")).andExpect(status().isNoContent());
        mvc.perform(metrics("order-service")).andExpect(status().isOk())
                .andExpect(jsonPath("$.samples[4].rps").value(400));
    }

    @Test
    void rejectsUnknownIdentityAndInvalidSampleCounts() throws Exception {
        mvc.perform(metrics("missing")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        mvc.perform(metrics("order-service").param("sampleCount", "0")).andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.instance").value("/stub/v1/metrics"))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.correlationId").value(nullValue()));
        mvc.perform(metrics("order-service").param("sampleCount", "6")).andExpect(status().isBadRequest());
        mvc.perform(get("/stub/v1/metrics")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void rejectsUnalignedFixtureWithoutReplacingCurrentValues() throws Exception {
        mvc.perform(put(FIXTURES).contentType(MediaType.APPLICATION_JSON).content("""
                {"clusterRef":"demo-cluster","namespace":"shop","deploymentName":"order-service",
                 "rps":[5,4,3],"cpuPercent":[10,20],"networkBytesPerSecond":[100,200,300],
                 "sampleAgeSeconds":0,"spacingSeconds":10}
                """)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mvc.perform(metrics("order-service")).andExpect(jsonPath("$.samples[4].rps").value(400));
    }

    @Test
    void exposesOpenApiAndSwaggerUi() throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/stub/v1/metrics'].get").exists());
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
    }

    private static MockHttpServletRequestBuilder metrics(String deploymentName) {
        return get("/stub/v1/metrics").param("clusterRef", "demo-cluster")
                .param("namespace", "shop").param("deploymentName", deploymentName);
    }
}
