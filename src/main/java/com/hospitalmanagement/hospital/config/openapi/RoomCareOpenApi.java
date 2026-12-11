package com.hospitalmanagement.hospital.config.openapi;

import static io.swagger.v3.oas.models.PathItem.HttpMethod.GET;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.POST;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.PUT;

import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.BAD_REQUEST;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.DOCTOR_LOOKUP_LIMIT;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.OUTPATIENT;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.STAFF_REQUIRED;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.response;

final class RoomCareOpenApi {
    private RoomCareOpenApi() {
    }

    public static void document(OperationDocumentation api) {
        api.describe(
                GET,
                OUTPATIENT + "/workspace-grants",
                "Check the caller's room coordination, cashier and pharmacy eligibility",
                response(200, "Assignment flags for the signed-in staff member"),
                STAFF_REQUIRED
        );

        api.describe(
                GET,
                OUTPATIENT + "/room-encounters/assigned",
                "List the caller's managed room encounters needing care or visit closure",
                response(200, "Assigned encounters, patient display names and ticket progress"),
                BAD_REQUEST,
                response(403, "Active Hospital doctor profile and eligible doctor account required")
        );

        api.describe(
                POST,
                OUTPATIENT + "/reception/tickets/{ticketId}/miss",
                "Mark a called reception ticket missed before registration",
                response(200, "OK"),
                BAD_REQUEST,
                response(404, "Reception ticket not found"),
                response(409, "Ticket state or expected change timestamp conflict")
        );

        api.describe(
                POST,
                OUTPATIENT + "/reception/tickets/{ticketId}/recover",
                "Recover a missed reception ticket held by this staff member",
                response(200, "OK"),
                BAD_REQUEST,
                response(404, "Reception ticket not found"),
                response(409, "Desk occupied, stale timestamp or ticket cannot be recovered")
        );

        api.describe(
                POST,
                OUTPATIENT + "/room-encounters/{encounterId}/arrival",
                "Confirm physical arrival for the called paid room",
                response(200, "OK"),
                BAD_REQUEST,
                response(404, "Paid room encounter not found"),
                response(409, "Room, ticket or active care conflict")
        );

        api.describe(
                POST,
                OUTPATIENT + "/room-encounters/{encounterId}/completion",
                "Complete an in-progress room as the assigned physician",
                response(200, "OK"),
                BAD_REQUEST,
                response(404, "Paid room encounter outside the assignment"),
                response(409, "Room state, missing chart evidence, draft prescriptions, "
                        + "or unresolved required ancillary work"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                POST,
                OUTPATIENT + "/room-encounters/{encounterId}/departure",
                "Record that the patient left during started or paused care",
                response(200, "Room closed as incomplete and its ticket cancelled"),
                BAD_REQUEST,
                response(404, "Paid room encounter outside the assignment"),
                response(409, "Room state changed or a different departure was recorded"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                POST,
                OUTPATIENT + "/room-encounters/{encounterId}/pause",
                "Release the room while the assigned physician awaits selected results",
                response(200, "Original room and ticket paused"),
                BAD_REQUEST,
                response(404, "Paid room encounter outside the assignment"),
                response(409, "Room is not in progress or selected results are already ready"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                POST,
                OUTPATIENT + "/room-encounters/{encounterId}/resume",
                "Resume the paused encounter and reclaim its original ticket",
                response(200, "Original room and ticket serving"),
                BAD_REQUEST,
                response(404, "Paid room encounter outside the assignment"),
                response(409, "Room occupied, patient active elsewhere or awaited results pending"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                PUT,
                OUTPATIENT + "/room-encounters/{encounterId}/physician",
                "Assign or replace the physician as an operator of this room",
                response(200, "OK"),
                BAD_REQUEST,
                response(404, "Paid room encounter not found"),
                response(409, "Stale room state or ineligible physician"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                POST,
                OUTPATIENT + "/room-encounters/{encounterId}/skip",
                "Record a patient-requested skip as an operator of this room",
                response(200, "OK"),
                BAD_REQUEST,
                response(404, "Paid room encounter not found"),
                response(409, "Invalid room state, draft prescriptions, or unresolved ancillary work")
        );

        api.describe(
                POST,
                OUTPATIENT + "/room-encounters/{encounterId}/start",
                "Start room examination as the currently assigned physician",
                response(200, "OK"),
                BAD_REQUEST,
                response(404, "Paid room encounter outside the assignment"),
                response(409, "Room, ticket or physician profile conflict"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                POST,
                OUTPATIENT + "/rooms/{roomId}/calls",
                "Claim the next waiting ticket in a vacant assigned room",
                response(200, "Room ticket called or replayed"),
                response(204, "No waiting room ticket"),
                BAD_REQUEST,
                response(409, "Room occupied or request ID conflict")
        );

        api.describe(
                GET,
                OUTPATIENT + "/rooms/{roomId}/tickets",
                "List waiting, missed, paused and serving tickets by clinic date",
                response(200, "OK"),
                response(400, "Invalid room, clinic date or page")
        );

        api.describe(
                GET,
                OUTPATIENT + "/rooms/{roomId}/tickets/current",
                "Read the currently called ticket in an assigned room",
                response(200, "Serving ticket"),
                response(204, "No serving ticket"),
                BAD_REQUEST
        );

        api.describe(
                GET,
                OUTPATIENT + "/rooms/{roomId}/tickets/{ticketId}",
                "Read a specific ticket in an assigned room",
                response(200, "OK"),
                BAD_REQUEST,
                response(404, "Ticket outside this room")
        );

        api.describe(
                POST,
                OUTPATIENT + "/rooms/{roomId}/tickets/{ticketId}/miss",
                "Mark a called room ticket missed before arrival",
                response(200, "OK"),
                BAD_REQUEST,
                response(404, "Ticket outside this room"),
                response(409, "Ticket state or expected change timestamp conflict")
        );

        api.describe(
                POST,
                OUTPATIENT + "/rooms/{roomId}/tickets/{ticketId}/recover",
                "Recover the original missed ticket in a vacant assigned room",
                response(200, "OK"),
                BAD_REQUEST,
                response(404, "Ticket outside this room"),
                response(409, "Room occupied, patient active elsewhere or ticket state conflict")
        );

        api.describe(
                GET,
                OUTPATIENT + "/visits/{visitId}/progress",
                "Read authorized operational progress across a paid visit",
                response(200, "OK"),
                BAD_REQUEST,
                response(404, "Paid visit unavailable"),
                DOCTOR_LOOKUP_LIMIT
        );
    }
}
