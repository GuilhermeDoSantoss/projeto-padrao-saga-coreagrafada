package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.web;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.IdempotencyKeyReusedException;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ProductNotFoundException;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ReservationNotFoundException;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared.DomainValidationException;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.stock.InsufficientStockException;
import io.github.guilhermedosantoss.sagacommerce.messaging.tracing.MessageTracing;
import io.github.guilhermedosantoss.sagacommerce.messaging.tracing.W3cTraceContext;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * RFC 9457 problem details for every error (blueprint §17): standard members plus {@code code},
 * {@code timestamp} and, for validation, {@code validationErrors}. {@code type} is {@code
 * urn:saga-commerce:problem:<code>}. Never exposes stack traces, SQL or framework messages.
 * ({@code traceId} is the current trace, when there is one.)
 */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);
    private static final String RETRY_AFTER_SECONDS = "5";

    private final MessageTracing tracing;

    /** Without tracing (unit tests): no {@code traceId} member. */
    ApiExceptionHandler() {
        this(MessageTracing.NOOP);
    }

    @Autowired
    ApiExceptionHandler(ObjectProvider<MessageTracing> tracing) {
        this(tracing.getIfAvailable(() -> MessageTracing.NOOP));
    }

    ApiExceptionHandler(MessageTracing tracing) {
        this.tracing = tracing;
    }

    /**
     * PEND-F6-02: the trace id of the request as an RFC 9457 extension member, so a client reporting an error hands
     * over the key to its trace (Jaeger) and logs (Loki). An opaque correlation value, not a secret. Left out when there
     * is no trace context; a telemetry failure never changes the error response.
     */
    private void addTraceId(ProblemDetail problem) {
        try {
            W3cTraceContext context = tracing.current();
            if (context.isPresent()) {
                problem.setProperty("traceId", context.traceId());
            }
        } catch (RuntimeException ex) {
            log.debug("Could not add the trace id to the error response", ex);
        }
    }

    @ExceptionHandler(DomainValidationException.class)
    ResponseEntity<Object> handleDomainValidation(DomainValidationException ex, HttpServletRequest request) {
        return problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Invalid request", ex.getMessage(), request);
    }

    @ExceptionHandler(ProductNotFoundException.class)
    ResponseEntity<Object> handleProductNotFound(ProductNotFoundException ex, HttpServletRequest request) {
        return problem(HttpStatus.NOT_FOUND, "PRODUCT_NOT_FOUND", "Product not found", ex.getMessage(), request);
    }

    @ExceptionHandler(ReservationNotFoundException.class)
    ResponseEntity<Object> handleReservationNotFound(ReservationNotFoundException ex, HttpServletRequest request) {
        return problem(
                HttpStatus.NOT_FOUND, "RESERVATION_NOT_FOUND", "Reservation not found", ex.getMessage(), request);
    }

    @ExceptionHandler(InsufficientStockException.class)
    ResponseEntity<Object> handleInsufficientStock(InsufficientStockException ex, HttpServletRequest request) {
        return problem(
                HttpStatus.CONFLICT,
                "INSUFFICIENT_AVAILABLE_STOCK",
                "Insufficient available stock",
                ex.getMessage(),
                request);
    }

    @ExceptionHandler(IdempotencyKeyReusedException.class)
    ResponseEntity<Object> handleKeyReused(IdempotencyKeyReusedException ex, HttpServletRequest request) {
        return problem(
                HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED", "Idempotency-Key reused", ex.getMessage(), request);
    }

    /**
     * The database cannot serve the request now. {@code TransactionSystemException} is a failed commit or rollback: when
     * the connection is lost inside a transaction, the rollback fails too and its exception replaces the original one.
     *
     * <p>The outcome of a failed commit is unknown, so only a request that can be repeated safely (a query, or a command
     * with an {@code Idempotency-Key}) is told to try again.
     */
    @ExceptionHandler({
        CannotCreateTransactionException.class,
        TransactionSystemException.class,
        DataAccessResourceFailureException.class,
        RecoverableDataAccessException.class,
        TransientDataAccessException.class
    })
    ResponseEntity<Object> handleDatabaseUnavailable(Exception ex, HttpServletRequest request) {
        log.warn(
                "Database unavailable while handling {} {}: {}",
                request.getMethod(),
                request.getRequestURI(),
                ex.toString());
        boolean repeatable = HttpMethod.GET.matches(request.getMethod())
                || request.getHeader(ProductController.IDEMPOTENCY_KEY) != null;
        ResponseEntity<Object> response = problem(
                HttpStatus.SERVICE_UNAVAILABLE,
                "SERVICE_UNAVAILABLE",
                "Service temporarily unavailable",
                repeatable
                        ? "The request could not be processed now; retry later (with the same Idempotency-Key, if any)"
                        : "The request may not have been processed; check the catalog before sending it again",
                request);
        if (!repeatable) {
            return response;
        }
        return ResponseEntity.status(response.getStatusCode())
                .header(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS)
                .body(response.getBody());
    }

    @ExceptionHandler(RequestBodyTooLargeException.class)
    ResponseEntity<Object> handleBodyTooLarge(RequestBodyTooLargeException ex, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).body(bodyTooLarge(ex, request.getRequestURI()));
    }

    private ProblemDetail bodyTooLarge(RequestBodyTooLargeException ex, String path) {
        return build(
                HttpStatus.CONTENT_TOO_LARGE, "PAYLOAD_TOO_LARGE", "Request body too large", ex.getMessage(), path);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> handleUnexpected(Exception ex, HttpServletRequest request) {
        log.error("Unexpected error on {} {}", request.getMethod(), request.getRequestURI(), ex);
        return problem(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "INTERNAL_ERROR",
                "Internal error",
                "An unexpected error occurred",
                request);
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<Map<String, String>> errors = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> Map.of("field", error.getField(), "message", String.valueOf(error.getDefaultMessage())))
                .toList();
        ProblemDetail body = build(
                HttpStatus.BAD_REQUEST,
                "VALIDATION_FAILED",
                "Invalid request",
                "One or more fields are invalid",
                path(request));
        body.setProperty("validationErrors", errors);
        return ResponseEntity.badRequest().body(body);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        for (Throwable cause = ex.getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof RequestBodyTooLargeException tooLarge) {
                // the limit was crossed inside a field value: the JSON reader wraps the exception (A-F6)
                return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).body(bodyTooLarge(tooLarge, path(request)));
            }
        }
        // the parser message may name internal classes: keep it in the log only
        log.debug("Unreadable request body: {}", ex.getMessage());
        return ResponseEntity.badRequest()
                .body(build(
                        HttpStatus.BAD_REQUEST,
                        "MALFORMED_REQUEST",
                        "Malformed request",
                        "The request body is missing, is not valid JSON or has unknown fields",
                        path(request)));
    }

    @Override
    protected ResponseEntity<Object> handleServletRequestBindingException(
            ServletRequestBindingException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        String detail = ex instanceof MissingRequestHeaderException missing
                ? "Required header '" + missing.getHeaderName() + "' is missing"
                : "The request is missing required parameters";
        return ResponseEntity.badRequest()
                .body(build(HttpStatus.BAD_REQUEST, "MISSING_PARAMETER", "Missing parameter", detail, path(request)));
    }

    /** Spring reports a missing query parameter here, not in {@code handleServletRequestBindingException}. */
    @Override
    protected ResponseEntity<Object> handleMissingServletRequestParameter(
            MissingServletRequestParameterException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {
        String detail = "Required parameter '" + ex.getParameterName() + "' is missing";
        return ResponseEntity.badRequest()
                .body(build(HttpStatus.BAD_REQUEST, "MISSING_PARAMETER", "Missing parameter", detail, path(request)));
    }

    @Override
    protected ResponseEntity<Object> handleTypeMismatch(
            TypeMismatchException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return ResponseEntity.badRequest()
                .body(build(
                        HttpStatus.BAD_REQUEST,
                        "INVALID_PARAMETER",
                        "Invalid parameter",
                        "Parameter '" + ex.getPropertyName() + "' has an invalid format",
                        path(request)));
    }

    /** Remaining framework errors (405, 406, 415, no handler...): add our extensions to Spring's problem. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex, Object body, HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        // Spring passes body == null for its own exceptions and builds the ProblemDetail in super
        ResponseEntity<Object> response = super.handleExceptionInternal(ex, body, headers, statusCode, request);
        if (response != null && response.getBody() instanceof ProblemDetail problem && lacksExtensions(problem)) {
            HttpStatus known = HttpStatus.resolve(problem.getStatus());
            String code = known != null ? known.name() : "HTTP_" + problem.getStatus();
            problem.setType(type(code));
            problem.setProperty("code", code);
            problem.setProperty("timestamp", Instant.now());
            addTraceId(problem);
            problem.setInstance(URI.create(path(request)));
        }
        return response;
    }

    private static boolean lacksExtensions(ProblemDetail problem) {
        Map<String, Object> properties = problem.getProperties();
        return properties == null || !properties.containsKey("code");
    }

    private ResponseEntity<Object> problem(
            HttpStatus status, String code, String title, String detail, HttpServletRequest request) {
        return ResponseEntity.status(status).body(build(status, code, title, detail, request.getRequestURI()));
    }

    private ProblemDetail build(HttpStatus status, String code, String title, String detail, String path) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(type(code));
        problem.setTitle(title);
        problem.setInstance(URI.create(path));
        problem.setProperty("code", code);
        problem.setProperty("timestamp", Instant.now());
        addTraceId(problem);
        return problem;
    }

    private static URI type(String code) {
        return URI.create(
                "urn:saga-commerce:problem:" + code.toLowerCase(Locale.ROOT).replace('_', '-'));
    }

    private static String path(WebRequest request) {
        return request instanceof ServletWebRequest servlet
                ? servlet.getRequest().getRequestURI()
                : "/";
    }
}
