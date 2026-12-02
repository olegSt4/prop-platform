package org.prop.stub.modelregistry;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
class StubErrors extends ResponseEntityExceptionHandler {

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception exception, Object body,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (status.value() == 404) {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, "Resource not found.");
            problem.setProperty("code", "NOT_FOUND");
            problem.setProperty("correlationId", null);
            body = problem;
        }
        return super.handleExceptionInternal(exception, body, headers, status, request);
    }
}
