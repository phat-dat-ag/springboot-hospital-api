package com.hospitalmanagement.hospital.common.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public enum ErrorCode {
    ADMIN_ACCESS_CONFLICT(HttpStatus.CONFLICT, "Operational assignment or profile changed"),
    ADMIN_ACCOUNT_INELIGIBLE(HttpStatus.CONFLICT, "Account role or activation is incompatible"),

    // Client errors
    INVALID_REQUEST(HttpStatus.BAD_REQUEST, "Invalid request"),
    INVALID_ENUM_VALUE(HttpStatus.BAD_REQUEST, "Request contains an invalid enum value"),
    VALIDATION_ERROR(HttpStatus.BAD_REQUEST, "Request validation failed"),
    RESOURCE_NOT_FOUND(HttpStatus.NOT_FOUND, "Resource not found"),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "HTTP method not allowed"),

    PATIENT_ALREADY_EXISTS(
            HttpStatus.CONFLICT,
            "Medical record number is already registered"
    ),
    PATIENT_CCCD_CONFLICT(HttpStatus.CONFLICT, "CCCD is already registered to a patient"),
    PATIENT_BHYT_CONFLICT(HttpStatus.CONFLICT, "BHYT is already registered to a patient"),
    PATIENT_PORTAL_ACCESS_DENIED(HttpStatus.FORBIDDEN, "Patient portal access is not authorized"),
    PATIENT_PORTAL_UNLINKED(HttpStatus.FORBIDDEN, "Patient account has no active chart link"),
    CONTACT_DETAILS_REQUIRED(
            HttpStatus.BAD_REQUEST,
            "Each contact requires a nonblank phone, email or address"
    ),
    CONTACT_NAME_REQUIRED(
            HttpStatus.BAD_REQUEST,
            "Emergency and guardian contacts require a contact name"
    ),
    DUPLICATE_PRIMARY_CONTACT(
            HttpStatus.BAD_REQUEST,
            "Only one primary contact is allowed per contact type"
    ),
    INVALID_ACTOR_ID(
            HttpStatus.UNAUTHORIZED,
            "Authenticated user identity is invalid"
    ),
    PATIENT_SEARCH_FILTER_REQUIRED(
            HttpStatus.BAD_REQUEST,
            "At least one patient search filter is required"
    ),
    PATIENT_SEARCH_PAGE_OUT_OF_RANGE(
            HttpStatus.BAD_REQUEST,
            "Page offset exceeds the supported range"
    ),

    ENCOUNTER_NOT_FOUND(HttpStatus.NOT_FOUND, "Encounter not found"),
    CLINICAL_NOTE_NOT_FOUND(HttpStatus.NOT_FOUND, "Clinical note not found"),
    DIAGNOSIS_CODE_NOT_FOUND(HttpStatus.NOT_FOUND, "Active diagnosis code not found"),
    CONCLUSION_TEMPLATE_NOT_FOUND(HttpStatus.NOT_FOUND, "Active conclusion template not found"),
    ENCOUNTER_DIAGNOSIS_CONFLICT(HttpStatus.CONFLICT, "Active diagnosis code or primary already exists"),
    CLINICAL_NOTE_CONFLICT(HttpStatus.CONFLICT, "The note is no longer the requested draft"),
    CLINICAL_ENCOUNTER_NOT_IN_PROGRESS(HttpStatus.CONFLICT, "Examination is not in progress"),
    CLINICAL_DOCUMENTATION_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "Clinical documentation could not be recorded"),
    ENCOUNTER_ACCESS_DENIED(HttpStatus.FORBIDDEN, "Encounter action is not authorized"),
    ENCOUNTER_STATUS_CONFLICT(HttpStatus.CONFLICT, "Encounter status has changed; refresh the visit"),
    ENCOUNTER_TRANSITION_NOT_ALLOWED(HttpStatus.CONFLICT, "Encounter transition is not allowed"),
    ENCOUNTER_PATIENT_INACTIVE(HttpStatus.CONFLICT, "Encounter patient is inactive"),
    ENCOUNTER_DOCTOR_UNAVAILABLE(HttpStatus.CONFLICT, "Assigned doctor is unavailable or expired"),
    ENCOUNTER_START_REQUIRED(HttpStatus.CONFLICT, "Encounter requires a valid start timestamp"),
    ENCOUNTER_SIGNED_ASSESSMENT_REQUIRED(HttpStatus.CONFLICT, "A signed assessment is required"),
    ENCOUNTER_PRIMARY_DIAGNOSIS_REQUIRED(HttpStatus.CONFLICT, "Exactly one active primary diagnosis is required"),
    ENCOUNTER_CONCLUSION_REQUIRED(HttpStatus.CONFLICT, "A clinical conclusion is required"),
    ENCOUNTER_REASON_REQUIRED(HttpStatus.BAD_REQUEST, "Cancellation requires a nonblank reason"),
    ENCOUNTER_LOCK_CONFLICT(HttpStatus.CONFLICT, "Encounter is busy; refresh before trying again"),
    ENCOUNTER_IDEMPOTENCY_CONFLICT(HttpStatus.CONFLICT, "Idempotency key already used"),
    ENCOUNTER_OPEN_VISIT(HttpStatus.CONFLICT, "An open visit exists for that clinic day"),
    ENCOUNTER_SCHEDULE_INVALID(HttpStatus.BAD_REQUEST, "Schedule is outside the supported clinic dates"),

    OUTPATIENT_ACCESS_DENIED(HttpStatus.FORBIDDEN, "Outpatient action is not authorized"),
    PRESCRIPTION_CONFLICT(HttpStatus.CONFLICT, "Prescription status or revision has changed"),
    PRESCRIPTION_EMPTY(HttpStatus.CONFLICT, "Add prescription items before signing"),
    PRESCRIPTION_DRAFT_PENDING(HttpStatus.CONFLICT, "Sign or discard the room's drafts first"),
    OUTPATIENT_FINALIZATION_BLOCKED(HttpStatus.CONFLICT, "Resolve visit review blockers first"),
    OUTPATIENT_REVIEW_STALE(HttpStatus.CONFLICT, "Review the current visit evidence before signing"),
    OUTPATIENT_FINALIZATION_CONFLICT(HttpStatus.CONFLICT, "The visit already has a finalization"),
    OUTPATIENT_SETTLEMENT_BLOCKED(HttpStatus.CONFLICT, "Resolve settlement review blockers first"),
    OUTPATIENT_SETTLEMENT_MOVEMENT_REQUIRED(HttpStatus.CONFLICT,
            "Confirm the actual collection or refund before settling this visit"),
    OUTPATIENT_SETTLEMENT_STALE(HttpStatus.CONFLICT, "Review the current settlement totals first"),
    OUTPATIENT_SETTLEMENT_CONFLICT(HttpStatus.CONFLICT, "The visit has already been settled"),
    PHARMACY_SETTLEMENT_REQUIRED(HttpStatus.CONFLICT, "Settle the outpatient visit before purchase"),
    PHARMACY_PRESCRIPTION_INELIGIBLE(HttpStatus.CONFLICT, "Select a current signed prescription"),
    PHARMACY_ALREADY_DISPENSED(HttpStatus.CONFLICT, "The prescription has already been dispensed"),
    PHARMACY_SALE_PENDING(HttpStatus.CONFLICT, "An earlier pharmacy sale is still open"),
    PHARMACY_REVIEW_STALE(HttpStatus.CONFLICT, "Review the current prescription and prices again"),
    PHARMACY_ITEMS_UNAVAILABLE(HttpStatus.CONFLICT, "Resolve the listed prescription items before sale"),
    PHARMACY_PRODUCT_UNAVAILABLE(HttpStatus.CONFLICT, "Configure an active pharmacy product first"),
    PHARMACY_STOCK_UNIT_CONFLICT(HttpStatus.CONFLICT, "A configured stock unit cannot be changed"),
    PHARMACY_LOT_CONFLICT(HttpStatus.CONFLICT, "The lot number already has a different expiry date"),
    ANCILLARY_SERVICE_UNAVAILABLE(HttpStatus.NOT_FOUND, "Active priced service not found"),
    ANCILLARY_ORDER_STATE(HttpStatus.CONFLICT, "Ancillary order state has changed; refresh the work"),
    ANCILLARY_STALE_DECISION(HttpStatus.CONFLICT, "Refresh the visit balance and review the orders"),
    ANCILLARY_PATIENT_PAY_UNKNOWN(
            HttpStatus.CONFLICT, "Record confirmed patient payment and coverage evidence"
    ),
    ANCILLARY_DEPOSIT_AMOUNT(HttpStatus.CONFLICT, "Review the required deposit or top-up amount"),
    ANCILLARY_DEPOSIT_REQUIRED(
            HttpStatus.CONFLICT, "Send the patient to the deposit counter for order authorization"
    ),
    ANCILLARY_RESULT_CONFLICT(HttpStatus.CONFLICT, "Refresh the current draft and result revision"),
    ANCILLARY_RESULTS_PENDING(HttpStatus.CONFLICT, "Resolve the listed ancillary orders first"),
    OUTPATIENT_ROOM_BUSY(HttpStatus.CONFLICT, "The room is already serving a ticket"),
    OUTPATIENT_RECEPTION_BUSY(HttpStatus.CONFLICT, "Finish the current reception service first"),
    OUTPATIENT_RECEPTION_CAPACITY(
            HttpStatus.CONFLICT, "Reception lane is full for the clinic day"
    ),
    OUTPATIENT_SCHEDULE_CONFLICT(HttpStatus.CONFLICT, "That doctor schedule already exists"),
    OUTPATIENT_SCHEDULING_CODE_CONFLICT(HttpStatus.CONFLICT, "That code is already in use"),
    OUTPATIENT_ROOM_STATE(HttpStatus.CONFLICT, "The room state has changed; refresh the visit"),
    OUTPATIENT_REQUEST_CONFLICT(HttpStatus.CONFLICT, "Request conflicts with its original use"),
    OUTPATIENT_TICKET_STATE(HttpStatus.CONFLICT, "Ticket is not eligible for this action"),
    OUTPATIENT_QUEUE_CATEGORY(
            HttpStatus.CONFLICT, "Payment category differs from the reception queue"
    ),
    OUTPATIENT_DUPLICATE_ROOM(HttpStatus.BAD_REQUEST, "Each selected room must be unique"),
    OUTPATIENT_ROOM_UNAVAILABLE(
            HttpStatus.CONFLICT, "Select active examination rooms and review the visit"
    ),
    OUTPATIENT_RATE_MISSING(
            HttpStatus.CONFLICT, "Ask a rate administrator to configure the current examination rate"
    ),
    OUTPATIENT_RATE_AMBIGUOUS(
            HttpStatus.CONFLICT, "Ask a rate administrator to resolve overlapping rates"
    ),
    OUTPATIENT_RATE_PERIOD(HttpStatus.CONFLICT, "Choose a valid later rate start date"),
    OUTPATIENT_AMOUNT_RANGE(HttpStatus.CONFLICT, "The examination amount exceeds the supported range"),
    OUTPATIENT_QUOTE_STALE(
            HttpStatus.CONFLICT, "Retrieve the visit and review its current examination quote"
    ),
    OUTPATIENT_ALREADY_PAID(HttpStatus.CONFLICT, "Examination payment has already been posted"),
    OUTPATIENT_PAYMENT_METHOD(
            HttpStatus.BAD_REQUEST, "Payment method must match the amount due"
    ),

    USER_INVALID_ROLE(HttpStatus.BAD_REQUEST, "User with invalid role"),
    USER_INVALID_RESPONSE(HttpStatus.BAD_REQUEST, "User response is invalid"),
    USER_UNAVAILABLE(HttpStatus.NOT_FOUND, "User is unavailable"),
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "User not found"),

    DOCTOR_ACCOUNT_NOT_FOUND(HttpStatus.CONFLICT, "Linked doctor account does not exist"),
    DOCTOR_ACCOUNT_INACTIVE(HttpStatus.CONFLICT, "Linked doctor account is inactive"),
    DOCTOR_ACCOUNT_ROLE_INVALID(HttpStatus.CONFLICT, "Linked account does not have the doctor role"),
    DOCTOR_ACCOUNT_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Doctor eligibility service unavailable"),
    DOCTOR_ACCOUNT_INVALID_RESPONSE(HttpStatus.BAD_GATEWAY, "Doctor eligibility response is invalid"),
    ENCOUNTER_REGISTRATION_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "Unable to register encounter"),

    // Server errors
    ENCOUNTER_CHANGE_FAILED(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "Unable to record encounter status change"
    ),
    PATIENT_ACCESS_LOG_FAILED(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "Unable to record patient access"
    ),
    INTERNAL_SERVER_ERROR(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "An unexpected error occurred"
    );

    private final HttpStatus status;
    private final String message;

    ErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }
}
