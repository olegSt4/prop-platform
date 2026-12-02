package org.prop.forecasting.application;

import java.util.UUID;

import org.springframework.http.HttpStatus;

public class ForecastProblem extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final UUID correlationId;
    private final UUID forecastId;

    public ForecastProblem(HttpStatus status, String code, String detail) {
        this(status, code, detail, null, null);
    }

    private ForecastProblem(HttpStatus status, String code, String detail, UUID correlationId, UUID forecastId) {
        super(detail);
        this.status = status;
        this.code = code;
        this.correlationId = correlationId;
        this.forecastId = forecastId;
    }

    ForecastProblem withIds(UUID correlationId, UUID forecastId) {
        return new ForecastProblem(status, code, getMessage(), correlationId, forecastId);
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public UUID correlationId() {
        return correlationId;
    }

    public UUID forecastId() {
        return forecastId;
    }

    public static ForecastProblem invalidMetrics(String detail) {
        return new ForecastProblem(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_METRICS", detail);
    }

    public static ForecastProblem invalidModel() {
        return new ForecastProblem(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_MODEL",
                "The active model type or parameters are invalid.");
    }
}
