package com.marketguard.dashboard;

import com.marketguard.application.CaseNotFoundException;
import com.marketguard.application.StaleCaseVersionException;
import com.marketguard.collector.auth.TossTokenUnavailableException;
import com.marketguard.collector.client.TossApiException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.ratelimiter.RequestNotPermitted;
import jakarta.validation.ConstraintViolationException;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

/** Maps failures to safe, stable HTTP responses for the dashboard API. */
@RestControllerAdvice
@Slf4j
public class ApiExceptionHandler {

    @ExceptionHandler({
            ConstraintViolationException.class,
            HandlerMethodValidationException.class,
            MethodArgumentNotValidException.class,
            MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class,
            HttpMessageNotReadableException.class,
            IllegalArgumentException.class
    })
    ResponseEntity<ApiError> badRequest(Exception ignored) {
        return ResponseEntity.badRequest().body(new ApiError("INVALID_REQUEST", "The request is invalid"));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ApiError> methodNotAllowed(HttpRequestMethodNotSupportedException exception) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED);
        Set<HttpMethod> supported = exception.getSupportedHttpMethods();
        if (supported != null && !supported.isEmpty()) {
            builder.allow(supported.toArray(HttpMethod[]::new));
        }
        return builder.body(new ApiError("METHOD_NOT_ALLOWED", "The HTTP method is not supported for this endpoint"));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ApiError> unsupportedMediaType(HttpMediaTypeNotSupportedException ignored) {
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                .body(new ApiError("UNSUPPORTED_MEDIA_TYPE", "The request content type is not supported"));
    }

    @ExceptionHandler(CaseNotFoundException.class)
    ResponseEntity<ApiError> notFound(CaseNotFoundException ignored) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ApiError("CASE_NOT_FOUND", "The requested case was not found"));
    }

    @ExceptionHandler(AnomalyNotFoundException.class)
    ResponseEntity<ApiError> anomalyNotFound(AnomalyNotFoundException ignored) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ApiError("ANOMALY_NOT_FOUND", "The requested anomaly was not found"));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ApiError> resourceNotFound(NoResourceFoundException ignored) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ApiError("RESOURCE_NOT_FOUND", "The requested resource was not found"));
    }

    @ExceptionHandler({StaleCaseVersionException.class, ObjectOptimisticLockingFailureException.class})
    ResponseEntity<ApiError> conflict(Exception ignored) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new ApiError("CASE_VERSION_CONFLICT", "The case was modified; reload and try again"));
    }

    @ExceptionHandler(TossApiException.class)
    ResponseEntity<ApiError> upstream(TossApiException exception) {
        HttpStatus status = exception.isRetryable() ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.BAD_GATEWAY;
        return ResponseEntity.status(status)
                .body(new ApiError("MARKET_DATA_UNAVAILABLE", "Market data is temporarily unavailable"));
    }

    @ExceptionHandler({ResourceAccessException.class, CallNotPermittedException.class, RequestNotPermitted.class,
            TossTokenUnavailableException.class})
    ResponseEntity<ApiError> transientUpstream(Exception ignored) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(new ApiError("MARKET_DATA_UNAVAILABLE", "Market data is temporarily unavailable"));
    }

    @ExceptionHandler(RestClientException.class)
    ResponseEntity<ApiError> invalidUpstreamResponse(RestClientException ignored) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(new ApiError("INVALID_MARKET_DATA_RESPONSE", "The market data response was invalid"));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiError> unexpected(Exception exception) {
        String errorId = UUID.randomUUID().toString();
        log.error("Unhandled API failure id={} type={}", errorId, exception.getClass().getSimpleName());
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(new ApiError("INTERNAL_ERROR", "The request could not be completed (error " + errorId + ")"));
    }
}
