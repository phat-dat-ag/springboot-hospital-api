package com.hospitalmanagement.hospital.config.openapi;

import static io.swagger.v3.oas.models.PathItem.HttpMethod.GET;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.POST;

import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.BAD_REQUEST;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.MISSING_KEY_OR_UNEXPECTED_FAILURE;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.OUTPATIENT;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.response;

final class IntakeOpenApi {
    private IntakeOpenApi() {
    }

    public static void document(OperationDocumentation api) {
        api.describe(
                POST,
                OUTPATIENT + "/examination-rates",
                "Schedule an effective-dated examination rate as ADMIN",
                response(201, "Examination rate scheduled"),
                BAD_REQUEST,
                response(409, "Effective date conflicts with existing rates")
        );

        api.describe(
                POST,
                OUTPATIENT + "/reception/calls",
                "Claim the next waiting reception ticket as STAFF",
                response(200, "Ticket called or replayed"),
                response(204, "No waiting reception ticket"),
                BAD_REQUEST,
                response(409, "Desk occupied or request ID conflict")
        );

        api.describe(
                GET,
                OUTPATIENT + "/reception/tickets",
                "List active reception tickets in a clinic date and lane as STAFF",
                response(200, "OK"),
                response(400, "Invalid reception queue, clinic date or page")
        );

        api.describe(
                POST,
                OUTPATIENT + "/reception/tickets",
                "Issue or replay an anonymous reception ticket as STAFF",
                response(200, "Original ticket replayed"),
                response(201, "Ticket issued"),
                BAD_REQUEST,
                response(409, "Request ID conflict or reception lane full for the clinic day")
        );

        api.describe(
                GET,
                OUTPATIENT + "/reception/tickets/{ticketId}",
                "Read a reception ticket as STAFF",
                response(200, "OK"),
                BAD_REQUEST,
                response(404, "Reception ticket not found")
        );

        api.describe(
                POST,
                OUTPATIENT + "/reception/tickets/{ticketId}/category-correction",
                "Cancel an unlinked normal ticket held by this staff member",
                response(200, "OK"),
                BAD_REQUEST,
                response(404, "Reception ticket not found"),
                response(409, "Ticket cannot be cancelled for category correction")
        );

        api.describe(
                POST,
                OUTPATIENT + "/reception/tickets/{ticketId}/visit",
                "Register a managed visit from this staff member's serving ticket",
                response(200, "Original registration replayed"),
                response(201, "Managed visit registered"),
                BAD_REQUEST,
                response(404, "Ticket or patient not found"),
                response(409, "Ticket, room, rate or open visit conflict")
        );

        api.describe(
                GET,
                OUTPATIENT + "/rooms",
                "List active examination rooms as STAFF",
                response(200, "OK"),
                BAD_REQUEST
        );

        api.describe(
                GET,
                OUTPATIENT + "/visits/{visitId}",
                "Review managed intake as its registrar or an assigned cashier",
                response(200, "OK"),
                BAD_REQUEST,
                response(404, "Managed visit not found"),
                response(409, "Current examination rate unavailable")
        );

        api.describe(
                POST,
                OUTPATIENT + "/visits/{visitId}/examination-payment",
                "Confirm the reviewed examination payment as an assigned cashier",
                response(200, "Original payment replayed"),
                response(201, "Examination payment posted"),
                BAD_REQUEST,
                response(404, "Managed visit not found"),
                response(409, "Stale quote, conflicting key or payment already posted"),
                MISSING_KEY_OR_UNEXPECTED_FAILURE
        );
    }
}
