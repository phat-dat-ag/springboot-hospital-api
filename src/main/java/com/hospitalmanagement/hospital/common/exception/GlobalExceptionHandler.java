package com.hospitalmanagement.hospital.common.exception;

import com.hospitalmanagement.hospital.common.response.APIError;
import com.hospitalmanagement.hospital.common.response.APIResponse;

import jakarta.validation.ConstraintViolationException;

import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import com.hospitalmanagement.hospital.logging.filter.RequestLoggingFilter;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@RestControllerAdvice
@RequiredArgsConstructor
public class GlobalExceptionHandler {
    private final UnreadableRequestDetails unreadableRequestDetails;

    private static final Logger log =
            LoggerFactory.getLogger(GlobalExceptionHandler.class);

    // 1. Business exceptions
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<@NonNull APIResponse<Void>> handleBusinessException(
            BusinessException ex
    ) {
        ErrorCode errorCode = ex.getErrorCode();
        stage(switch (errorCode) {
            case CLINICAL_DOCUMENTATION_FAILED, ENCOUNTER_CHANGE_FAILED,
                    ENCOUNTER_REGISTRATION_FAILED, PATIENT_ACCESS_LOG_FAILED -> "persistence";
            case DOCTOR_ACCOUNT_UNAVAILABLE, USER_INVALID_RESPONSE, USER_INVALID_ROLE -> "dependency";
            default -> switch (errorCode.getStatus().value()) {
                case 401 -> "authentication";
                case 403 -> "authorization";
                default -> "business";
            };
        });

        return buildErrorResponse(
                errorCode,
                ex.getMessage(),
                ex.getDetails()
        );
    }

    // 2. @Valid request body validation
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<@NonNull APIResponse<Void>> handleValidationException(
            MethodArgumentNotValidException ex
    ) {
        stage("validation");
        var invalidFields = ex.getBindingResult().getFieldErrors().stream()
                .limit(8)
                .map(error -> safeValidationLabel(error.getField(), error.getCode()))
                .toList();
        log.atInfo()
                .addKeyValue("event", "http.request.validation_failed")
                .addKeyValue("stage", "validation")
                .addKeyValue("validation.violations", invalidFields)
                .log("Request body validation failed");

        List<APIError.ErrorDetail> details =
                ex.getBindingResult()
                        .getFieldErrors()
                        .stream()
                        .map(fieldError -> new APIError.ErrorDetail(
                                fieldError.getField(),
                                "INVALID_FIELD",
                                fieldError.getDefaultMessage() != null
                                        ? fieldError.getDefaultMessage()
                                        : "Invalid value"
                        ))
                        .toList();

        return buildErrorResponse(
                ErrorCode.VALIDATION_ERROR,
                ErrorCode.VALIDATION_ERROR.getMessage(),
                new APIError(details)
        );
    }

    // 3. Method-level or parameter validation
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<@NonNull APIResponse<Void>> handleConstraintViolation(
            ConstraintViolationException ex
    ) {
        stage("validation");
        var invalidFields = ex.getConstraintViolations().stream()
                .limit(8)
                .map(violation -> safeValidationLabel(
                        violation.getPropertyPath().toString(),
                        violation.getConstraintDescriptor().getAnnotation()
                                .annotationType().getSimpleName()
                ))
                .toList();
        log.atInfo()
                .addKeyValue("event", "http.request.validation_failed")
                .addKeyValue("stage", "validation")
                .addKeyValue("validation.violations", invalidFields)
                .log("Request parameter validation failed");

        List<APIError.ErrorDetail> details =
                ex.getConstraintViolations()
                        .stream()
                        .map(violation -> new APIError.ErrorDetail(
                                violation.getPropertyPath().toString(),
                                "INVALID_FIELD",
                                violation.getMessage()
                        ))
                        .toList();

        return buildErrorResponse(
                ErrorCode.VALIDATION_ERROR,
                ErrorCode.VALIDATION_ERROR.getMessage(),
                new APIError(details)
        );
    }

    // 4. Invalid JSON or unreadable request body
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<@NonNull APIResponse<Void>> handleInvalidRequestBody(
            HttpMessageNotReadableException ex
    ) {
        stage("request_binding");
        var invalidEnum = unreadableRequestDetails.invalidEnum(ex);
        if (invalidEnum.isPresent()) {
            var details = invalidEnum.get();
            if (RequestContextHolder.getRequestAttributes()
                    instanceof ServletRequestAttributes attributes
            ) {
                RequestLoggingFilter.recordValidationDetails(
                        attributes.getRequest(),
                        details.field(),
                        details.allowedValues()
                );
            }
            return buildErrorResponse(
                    ErrorCode.INVALID_ENUM_VALUE,
                    ErrorCode.INVALID_ENUM_VALUE.getMessage(),
                    new APIError(List.of(new APIError.ErrorDetail(
                            details.field(),
                            "INVALID_ENUM_VALUE",
                            "Must be one of: " + String.join(", ", details.allowedValues())
                    )))
            );
        }
        return buildErrorResponse(
                ErrorCode.INVALID_REQUEST,
                ErrorCode.INVALID_REQUEST.getMessage(),
                null
        );
    }

    // 5. Unsupported HTTP method
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<@NonNull APIResponse<Void>> handleMethodNotAllowed(
            HttpRequestMethodNotSupportedException ex
    ) {
        stage("routing");
        return buildErrorResponse(
                ErrorCode.METHOD_NOT_ALLOWED,
                ErrorCode.METHOD_NOT_ALLOWED.getMessage(),
                null
        );
    }

    // 6. Resource or endpoint not found
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<@NonNull APIResponse<Void>> handleResourceNotFound(
            NoResourceFoundException ex
    ) {
        stage("routing");
        return buildErrorResponse(
                ErrorCode.RESOURCE_NOT_FOUND,
                ErrorCode.RESOURCE_NOT_FOUND.getMessage(),
                null
        );
    }

    // 7. Database integrity errors not mapped elsewhere
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<@NonNull APIResponse<Void>> handleDataIntegrityViolation(
            DataIntegrityViolationException ex
    ) {
        stage("persistence");
        return buildErrorResponse(
                ErrorCode.INVALID_REQUEST,
                "The request conflicts with existing data",
                null
        );
    }

    // 8. Unexpected exceptions
    @ExceptionHandler(Exception.class)
    public ResponseEntity<@NonNull APIResponse<Void>> handleUnexpectedException(
            Exception ex,
            HttpServletRequest request
    ) {
        if (ex instanceof MissingRequestHeaderException missing) {
            bindingFailure(missing.getHeaderName(), "MISSING_HEADER");
        } else {
            stage("unexpected");
        }

        if (!RequestLoggingFilter.recordHandledFailure(request, ex)) {
            log.error("Unexpected application error", ex);
        }

        return buildErrorResponse(
                ErrorCode.INTERNAL_SERVER_ERROR,
                ErrorCode.INTERNAL_SERVER_ERROR.getMessage(),
                null
        );
    }

    // Missing or incorrectly typed query parameters are client errors.
    @ExceptionHandler({MissingServletRequestParameterException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<@NonNull APIResponse<Void>> handleInvalidParameter(Exception ex) {
        String field = ex instanceof MissingServletRequestParameterException missing
                ? missing.getParameterName()
                : ((MethodArgumentTypeMismatchException) ex).getName();
        bindingFailure(field, ex instanceof MissingServletRequestParameterException
                ? "MISSING_PARAMETER" : "TYPE_MISMATCH");
        return buildErrorResponse(
                ErrorCode.INVALID_REQUEST,
                ErrorCode.INVALID_REQUEST.getMessage(),
                new APIError(List.of(new APIError.ErrorDetail(
                        field, "INVALID_FIELD", "Missing or invalid parameter value"
                )))
        );
    }

    private static void bindingFailure(String field, String rule) {
        stage("request_binding");
        log.atInfo()
                .addKeyValue("event", "http.request.validation_failed")
                .addKeyValue("stage", "request_binding")
                .addKeyValue("validation.violations", List.of(safeValidationLabel(field, rule)))
                .log("Request binding failed");
    }

    private static String safeValidationLabel(String field, String rule) {
        boolean safeField = field != null && field.length() <= 128
                && field.matches("[A-Za-z][A-Za-z0-9_-]*(?:\\[\\d{1,6}\\]|\\.[A-Za-z][A-Za-z0-9_]*)*");
        boolean safeRule = rule != null && rule.length() <= 40 && rule.matches("[A-Za-z0-9_]+");
        return (safeField ? field : "request") + ":" + (safeRule ? rule : "INVALID_FIELD");
    }

    private static void stage(String stage) {
        if (RequestContextHolder.getRequestAttributes()
                instanceof ServletRequestAttributes attributes) {
            RequestLoggingFilter.recordFailureStage(attributes.getRequest(), stage);
        }
    }

    // Shared response builder
    private ResponseEntity<@NonNull APIResponse<Void>> buildErrorResponse(
            ErrorCode errorCode,
            String message,
            APIError error
    ) {
        if (RequestContextHolder.getRequestAttributes()
                instanceof ServletRequestAttributes attributes
        ) {
            RequestLoggingFilter.recordErrorCode(
                    attributes.getRequest(),
                    errorCode.name()
            );
        }
        APIResponse<Void> response = APIResponse.failure(
                errorCode.name(),
                message,
                error
        );

        return ResponseEntity
                .status(errorCode.getStatus())
                .body(response);
    }
}
