package org.prop.infrastructure.application;

import org.springframework.http.HttpStatus;

public class ServiceProblem extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public ServiceProblem(HttpStatus status, String code, String detail) {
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
}
