package org.prop.stub.kubernetes.api;

import java.util.NoSuchElementException;

import org.prop.stub.kubernetes.application.KubernetesSimulation;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
class StubErrors extends ResponseEntityExceptionHandler {

    @ExceptionHandler(NoSuchElementException.class)
    ProblemDetail notFound(NoSuchElementException exception) {
        return problem(HttpStatus.NOT_FOUND, "NOT_FOUND", exception.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail invalidRequest(IllegalArgumentException exception) {
        return problem(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", exception.getMessage());
    }

    @ExceptionHandler(KubernetesSimulation.AccessDenied.class)
    ProblemDetail accessDenied(KubernetesSimulation.AccessDenied exception) {
        return problem(HttpStatus.FORBIDDEN, "ACCESS_DENIED", exception.getMessage());
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception exception, Object body,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (status.value() == 400) {
            body = problem(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Invalid request body or parameters.");
        } else if (status.value() == 404) {
            body = problem(HttpStatus.NOT_FOUND, "NOT_FOUND", "Resource not found.");
        }
        return super.handleExceptionInternal(exception, body, headers, status, request);
    }

    private static ProblemDetail problem(HttpStatus status, String code, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setProperty("code", code);
        problem.setProperty("correlationId", null);
        return problem;
    }
}
