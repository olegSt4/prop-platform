package org.prop.telemetry.application;

import org.springframework.http.HttpStatus;

public class TelemetryProblem extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public TelemetryProblem(HttpStatus status, String code, String detail) {
        super(detail);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public static TelemetryProblem invalidMetrics(String detail) {
        return new TelemetryProblem(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_METRICS", detail);
    }
}
