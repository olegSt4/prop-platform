package org.prop.forecasting.api;

import java.net.URI;

import com.fasterxml.jackson.databind.node.NullNode;
import jakarta.servlet.http.HttpServletRequest;
import org.prop.forecasting.application.ForecastProblem;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class ForecastErrors {

    @ExceptionHandler(ForecastProblem.class)
    ProblemDetail serviceProblem(ForecastProblem error, HttpServletRequest request) {
        ProblemDetail problem = response(error.status(), error.code(), error.getMessage(), request);
        if (error.correlationId() != null) {
            problem.setProperty("correlationId", error.correlationId());
        }
        if (error.forecastId() != null) {
            problem.setProperty("forecastId", error.forecastId());
        }
        return problem;
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    ProblemDetail invalidRequest(HttpServletRequest request) {
        return response(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Invalid forecast generation request.", request);
    }

    private ProblemDetail response(HttpStatus status, String code, String detail, HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("code", code);
        problem.setProperty("correlationId", NullNode.getInstance());
        return problem;
    }
}
