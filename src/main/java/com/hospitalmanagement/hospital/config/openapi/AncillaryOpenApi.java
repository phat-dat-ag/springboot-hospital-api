package com.hospitalmanagement.hospital.config.openapi;

import static io.swagger.v3.oas.models.PathItem.HttpMethod.GET;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.POST;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.PUT;

import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.BAD_REQUEST;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.DOCTOR_LOOKUP_LIMIT;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.MISSING_KEY_OR_UNEXPECTED_FAILURE;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.OUTPATIENT;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.response;

final class AncillaryOpenApi {
    private AncillaryOpenApi() {
    }

    public static void document(OperationDocumentation api) {
        api.describe(
                GET,
                OUTPATIENT + "/ancillary/service-grants",
                "List the caller's active ancillary service grants",
                response(200, "Granted services and verification permission, or an empty list"),
                BAD_REQUEST
        );

        api.describe(
                GET,
                OUTPATIENT + "/ancillary/catalog",
                "List active ancillary services at their effective clinic-date tariff",
                response(200, "OK"),
                BAD_REQUEST,
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                POST,
                OUTPATIENT + "/visits/{visitId}/ancillary-deposits",
                "Record an agreed ancillary deposit or top-up without allocating it to orders",
                response(200, "Exact committed deposit replayed"),
                response(201, "Deposit posted"), BAD_REQUEST,
                response(403, "Active cashier assignment required"),
                response(404, "Paid managed visit unavailable"),
                response(409, "Stale financial revision or request conflict")
        );

        api.describe(
                POST,
                OUTPATIENT + "/ancillary/services/{serviceId}/orders/{orderId}/performance",
                "Record performed work and post its approved charge",
                response(200, "OK"),
                BAD_REQUEST,
                response(404, "Order outside the selected service"),
                response(409, "Order has no authorization or cannot be performed")
        );

        api.describe(
                PUT,
                OUTPATIENT + "/ancillary/services/{serviceId}/orders/{orderId}/result-draft",
                "Enter a result or correction draft for performed work",
                response(200, "OK"),
                BAD_REQUEST,
                response(404, "Order outside the selected service or attachment outside the "
                        + "encounter"),
                response(409, "Stale revision or invalid order state")
        );

        api.describe(
                POST,
                OUTPATIENT + "/ancillary/services/{serviceId}/orders/{orderId}/result-verification",
                "Verify the reviewed draft as a distinct assigned verifier",
                response(200, "OK"),
                BAD_REQUEST,
                response(404, "Order outside the selected service"),
                response(409, "Stale draft or invalid result state")
        );

        api.describe(
                GET,
                OUTPATIENT + "/ancillary/services/{serviceId}/orders/{orderId}/results",
                "Read authorized service result history and visible draft",
                response(200, "OK"),
                BAD_REQUEST,
                response(404, "Order outside the selected service")
        );

        api.describe(
                POST,
                OUTPATIENT + "/ancillary/services/{serviceId}/orders/{orderId}/start",
                "Claim authorized work as an assigned service operator",
                response(200, "OK"),
                BAD_REQUEST,
                response(404, "Order outside the selected service"),
                response(409, "Order has no authorization or cannot be claimed")
        );

        api.describe(
                POST,
                OUTPATIENT + "/ancillary/services/{serviceId}/orders/{orderId}/work-start",
                "Record actual work beginning as the assigned performer",
                response(200, "Physical work start recorded"),
                response(404, "Order outside the selected service"),
                response(409, "Order has no authorization or work cannot begin")
        );

        api.describe(
                GET,
                OUTPATIENT + "/ancillary/services/{serviceId}/worklist",
                "List assigned-service ancillary work and its authorization state",
                response(200, "Orders with caller-relative performer and room departure flags"),
                response(400, "Invalid service or page")
        );

        api.describe(
                GET,
                OUTPATIENT + "/room-encounters/{encounterId}/ancillary-orders",
                "Review ancillary orders for the currently assigned room",
                response(200, "OK"),
                BAD_REQUEST,
                response(404, "Room outside the assignment"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                POST,
                OUTPATIENT + "/room-encounters/{encounterId}/ancillary-orders",
                "Order a service for the assigned in-progress room",
                response(200, "Original ancillary order replayed"),
                response(201, "Ancillary order created"),
                BAD_REQUEST,
                response(404, "Room outside the assignment or ancillary service unavailable"),
                response(409, "Order, room, pricing or idempotency conflict"),
                MISSING_KEY_OR_UNEXPECTED_FAILURE,
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                POST,
                OUTPATIENT + "/room-encounters/{encounterId}/ancillary-orders/{orderId}/cancel",
                "Cancel unperformed work for the assigned room",
                response(200, "OK"),
                BAD_REQUEST,
                response(404, "Room or order outside the assignment"),
                response(409, "Order already performed or cancelled"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                POST,
                OUTPATIENT + "/visits/{visitId}/ancillary-authorizations",
                "Authorize selected ancillary orders as an assigned cashier",
                response(200, "Original authorization replayed"),
                response(201, "Ancillary authorization recorded"),
                BAD_REQUEST,
                response(404, "Paid visit or selected order unavailable"),
                response(409, "Stale balance, unknown patient share or conflicting authorization"),
                MISSING_KEY_OR_UNEXPECTED_FAILURE
        );

        api.describe(
                GET,
                OUTPATIENT + "/visits/{visitId}/ancillary-finance",
                "Review posted money and order commitments as an assigned cashier",
                response(200, "OK"),
                BAD_REQUEST,
                response(404, "Paid visit unavailable")
        );

        api.describe(
                GET,
                OUTPATIENT + "/visits/{visitId}/room-encounters/{encounterId}"
                        + "/ancillary-orders/{orderId}/results",
                "Read verified result history for the currently assigned room",
                response(200, "OK"),
                BAD_REQUEST,
                response(404, "Order outside the selected visit or room"),
                DOCTOR_LOOKUP_LIMIT
        );
    }
}
