package io.systemgraph.viewer.web;

import io.systemgraph.viewer.service.AssistantCapacityException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.net.URI;

@RestControllerAdvice
public class ApiExceptionHandler {
    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail invalidRequest(IllegalArgumentException exception, HttpServletRequest request) {
        return problem(
                HttpStatus.BAD_REQUEST,
                "Invalid request",
                exception.getMessage(),
                "INVALID_REQUEST",
                request
        );
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail validation(MethodArgumentNotValidException exception, HttpServletRequest request) {
        String detail = exception.getBindingResult().getFieldErrors().stream()
                .findFirst()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .orElse("Request validation failed.");
        return problem(
                HttpStatus.BAD_REQUEST,
                "Validation failed",
                detail,
                "VALIDATION_FAILED",
                request
        );
    }

    @ExceptionHandler(IllegalStateException.class)
    ProblemDetail invalidState(IllegalStateException exception, HttpServletRequest request) {
        return problem(
                HttpStatus.CONFLICT,
                "Request could not be completed",
                exception.getMessage(),
                "INVALID_STATE",
                request
        );
    }

    @ExceptionHandler(AssistantCapacityException.class)
    ProblemDetail assistantBusy(AssistantCapacityException exception, HttpServletRequest request) {
        return problem(
                HttpStatus.TOO_MANY_REQUESTS,
                "Local assistant is busy",
                exception.getMessage(),
                "ASSISTANT_BUSY",
                request
        );
    }

    private ProblemDetail problem(
            HttpStatus status,
            String title,
            String detail,
            String code,
            HttpServletRequest request
    ) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        problem.setType(URI.create("urn:system-graph:error:" + code.toLowerCase()));
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("code", code);
        return problem;
    }
}
