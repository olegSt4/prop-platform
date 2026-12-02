package org.prop.forecasting.application;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.prop.forecasting.domain.Forecast;
import org.prop.forecasting.domain.Forecast.ModelConfig;
import org.prop.forecasting.domain.Forecast.Prediction;
import org.prop.forecasting.domain.Forecast.Topology;
import org.prop.forecasting.domain.Forecast.WorkloadIdentity;
import org.prop.forecasting.domain.ForecastingModel;
import org.prop.forecasting.domain.MetricSample;
import org.prop.forecasting.integration.http.ForecastInputs;
import org.prop.forecasting.integration.messaging.ForecastPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class ForecastService {

    private final ForecastInputs inputs;
    private final ForecastingModel model;
    private final ForecastPublisher publisher;
    private final Clock clock;

    public ForecastService(ForecastInputs inputs, ForecastingModel model, ForecastPublisher publisher, Clock clock) {
        this.inputs = inputs;
        this.model = model;
        this.publisher = publisher;
        this.clock = clock;
    }

    public Forecast generate(UUID workloadId) {
        UUID correlationId = UUID.randomUUID();
        UUID forecastId = null;
        try {
            WorkloadIdentity workload = inputs.authorizedWorkload(workloadId);
            Topology topology = inputs.topology(workload);
            ModelConfig configuration = inputs.activeModel();
            validateModel(configuration);
            List<MetricSample> samples = inputs.metrics(workload, configuration.parameters().windowSize());
            validateWindow(samples, configuration.parameters().windowSize(), clock.instant());

            Instant windowEnd = samples.getLast().timestamp();
            Instant targetAt;
            Prediction prediction;
            Instant generatedAt;
            Instant ageLimit;
            try {
                targetAt = windowEnd.plusSeconds(configuration.parameters().forecastHorizonSeconds());
                prediction = model.predict(samples, targetAt);
                generatedAt = clock.instant();
                ageLimit = generatedAt.plusSeconds(60);
            } catch (IllegalArgumentException | DateTimeException error) {
                throw ForecastProblem.invalidMetrics("The metric window cannot produce a finite forecast.");
            }
            Instant validUntil = targetAt.isBefore(ageLimit) ? targetAt : ageLimit;
            if (!generatedAt.isBefore(validUntil)) {
                throw new ForecastProblem(HttpStatus.UNPROCESSABLE_ENTITY, "STALE_FORECAST",
                        "The forecast target has already expired.");
            }

            forecastId = UUID.randomUUID();
            Forecast forecast = new Forecast(forecastId, correlationId, workload, configuration, topology,
                    samples.getFirst().timestamp(), windowEnd, prediction, generatedAt, targetAt, validUntil);
            publisher.publish(forecast);
            return forecast;
        } catch (ForecastProblem error) {
            throw error.withIds(correlationId, forecastId);
        }
    }

    private static void validateModel(ModelConfig config) {
        if (!"LINEAR_TREND".equals(config.type()) || config.parameters().windowSize() < 2
                || config.parameters().windowSize() > 60 || config.parameters().forecastHorizonSeconds() < 1
                || config.parameters().forecastHorizonSeconds() > 3600) {
            throw ForecastProblem.invalidModel();
        }
    }

    private static void validateWindow(List<MetricSample> samples, int count, Instant now) {
        if (samples.size() != count || samples.getLast().timestamp().isAfter(now)
                || Duration.between(samples.getLast().timestamp(), now).compareTo(Duration.ofSeconds(60)) > 0) {
            throw ForecastProblem.invalidMetrics("The telemetry window has an invalid count or latest timestamp.");
        }
        // The model validates sample order and all values before evaluating the regression.
    }
}
