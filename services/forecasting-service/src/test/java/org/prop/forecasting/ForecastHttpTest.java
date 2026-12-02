package org.prop.forecasting;

import java.time.Clock;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.prop.forecasting.application.ForecastProblem;
import org.prop.forecasting.domain.Forecast;
import org.prop.forecasting.integration.messaging.ForecastPublisher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.prop.forecasting.ForecastUpstreams.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "spring.autoconfigure.exclude="
        + "org.springframework.boot.autoconfigure.amqp.RabbitAutoConfiguration")
@AutoConfigureMockMvc
class ForecastHttpTest {

    private static final ForecastUpstreams UPSTREAM = new ForecastUpstreams();

    @Autowired private MockMvc mvc;
    @MockitoBean private Clock clock;
    @MockitoBean private ForecastPublisher publisher;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        UPSTREAM.properties(registry);
    }

    @BeforeEach
    void setUp() {
        UPSTREAM.reset();
        when(clock.instant()).thenReturn(NOW);
    }

    @AfterAll
    static void stopUpstream() {
        UPSTREAM.close();
    }

    @Test
    void generatesNewIdsAndRetainsUpstreamTopologyAndTimestamps() throws Exception {
        generate().andExpect(status().isAccepted())
                .andExpect(jsonPath("$.correlationId").isString())
                .andExpect(jsonPath("$.forecastId").isString())
                .andExpect(jsonPath("$.workloadId").value(WORKLOAD.toString()))
                .andExpect(jsonPath("$.predictedRps").value(270.0))
                .andExpect(jsonPath("$.status").value("PUBLISHED"));
        assertThat(UPSTREAM.requests()).containsExactly(WORKLOAD_PATH, TOPOLOGY_PATH, MODEL_PATH,
                METRICS_PATH + "?" + METRICS_QUERY);
        generate().andExpect(status().isAccepted());
        ArgumentCaptor<Forecast> captor = ArgumentCaptor.forClass(Forecast.class);
        verify(publisher, times(2)).publish(captor.capture());
        Forecast first = captor.getAllValues().getFirst();
        Forecast second = captor.getAllValues().getLast();
        assertThat(first.forecastId()).isNotEqualTo(second.forecastId());
        assertThat(first.correlationId()).isNotEqualTo(second.correlationId());
        assertThat(first.windowStart()).isEqualTo(NOW.minusSeconds(250));
        assertThat(first.windowEnd()).isEqualTo(NOW.minusSeconds(10));
        assertThat(first.generatedAt()).isEqualTo(NOW);
        assertThat(first.targetAt()).isEqualTo(NOW.plusSeconds(50));
        assertThat(first.validUntil()).isEqualTo(first.targetAt());
        assertThat(first.topology().workloads()).hasSize(2).contains(first.workload());
        assertThat(first.topology().edges()).containsExactly(new Forecast.Edge(WORKLOAD, OTHER_WORKLOAD));
    }

    @Test
    void capsValidityAtSixtySecondsEvenForLongerHorizon() throws Exception {
        UPSTREAM.model = model("LINEAR_TREND", "5", "120");
        generate().andExpect(status().isAccepted());
        ArgumentCaptor<Forecast> captor = ArgumentCaptor.forClass(Forecast.class);
        verify(publisher).publish(captor.capture());
        assertThat(captor.getValue().targetAt()).isEqualTo(NOW.plusSeconds(110));
        assertThat(captor.getValue().validUntil()).isEqualTo(NOW.plusSeconds(60));
    }

    @Test
    void rejectsForecastExactlyAtTargetWhenTelemetryAcceptsSixtySecondSampleAge() throws Exception {
        UPSTREAM.metrics = metrics(NOW.minusSeconds(60));
        expectBeforeId(generate(), 422, "STALE_FORECAST");
    }

    @Test
    void propagatesInvalidTelemetryAndRejectsStaleSuccessfulPayload() throws Exception {
        UPSTREAM.metrics = new Reply(422, "{\"code\":\"INVALID_METRICS\"}");
        expectBeforeId(generate(), 422, "INVALID_METRICS");
        UPSTREAM.metrics = metrics(NOW.minusSeconds(61));
        expectBeforeId(generate(), 422, "INVALID_METRICS");
    }

    @ParameterizedTest
    @CsvSource({"OTHER,5,60", "LINEAR_TREND,1,60", "LINEAR_TREND,61,60", "LINEAR_TREND,5,0",
            "LINEAR_TREND,5,3601", "LINEAR_TREND,5,60.5", "LINEAR_TREND,999999999999,60"})
    void rejectsInvalidModelBeforeReadingTelemetry(String type, String count, String horizon) throws Exception {
        UPSTREAM.model = model(type, count, horizon);
        expectBeforeId(generate(), 422, "INVALID_MODEL");
        assertThat(UPSTREAM.requests()).containsExactly(WORKLOAD_PATH, TOPOLOGY_PATH, MODEL_PATH);
    }

    @Test
    void rejectsUnauthorizedAndUnknownWorkloads() throws Exception {
        UPSTREAM.workload = workload(false);
        expectBeforeId(generate(), 403, "ACCESS_DENIED");
        assertThat(UPSTREAM.requests()).containsExactly(WORKLOAD_PATH);
        UPSTREAM.workload = new Reply(404, "{}");
        expectBeforeId(generate(), 404, "NOT_FOUND");
    }

    @Test
    void mapsMalformedUnavailableAndTimedOutDependencies() throws Exception {
        UPSTREAM.topology = new Reply(200, "{oops");
        expectBeforeId(generate(), 502, "DEPENDENCY_ERROR");
        UPSTREAM.reset();
        UPSTREAM.model = new Reply(503, "{}");
        expectBeforeId(generate(), 503, "DEPENDENCY_UNAVAILABLE");
        UPSTREAM.reset();
        UPSTREAM.metrics = new Reply(504, "{}");
        expectBeforeId(generate(), 504, "DEPENDENCY_TIMEOUT");
    }

    @Test
    void rejectsTopologyIdentityConflictBeforePublication() throws Exception {
        UPSTREAM.topology = new Reply(200, UPSTREAM.topology.body().replace("order-service", "another-service"));
        expectBeforeId(generate(), 502, "DEPENDENCY_ERROR");
    }

    @Test
    void rejectsMalformedRequestWithNullCorrelationAndNoUpstreamCalls() throws Exception {
        for (String body : new String[] {"{}", "{", "{\"workloadId\":\"not-a-uuid\"}"}) {
            mvc.perform(post(FORECAST_PATH).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                    .andExpect(jsonPath("$.correlationId").hasJsonPath())
                    .andExpect(jsonPath("$.correlationId").isEmpty())
                    .andExpect(jsonPath("$.forecastId").doesNotHaveJsonPath());
        }
        assertThat(UPSTREAM.requests()).isEmpty();
        verifyNoInteractions(publisher);
    }

    @Test
    void reportsBothIdsForPublicationUncertainty() throws Exception {
        doThrow(new ForecastProblem(HttpStatus.SERVICE_UNAVAILABLE, "PUBLICATION_UNCERTAIN", "Confirmation lost."))
                .when(publisher).publish(any(Forecast.class));
        generate().andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PUBLICATION_UNCERTAIN"))
                .andExpect(jsonPath("$.correlationId").isString())
                .andExpect(jsonPath("$.forecastId").isString());
    }

    private ResultActions generate() throws Exception {
        return mvc.perform(post(FORECAST_PATH).contentType(MediaType.APPLICATION_JSON).content(REQUEST));
    }

    private void expectBeforeId(ResultActions response, int status, String code) throws Exception {
        response.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.correlationId").isString())
                .andExpect(jsonPath("$.forecastId").doesNotHaveJsonPath());
        verifyNoInteractions(publisher);
    }
}
