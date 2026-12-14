package com.hospitalmanagement.hospital.config.openapi;

import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.BAD_REQUEST;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.DOCTOR_LOOKUP_LIMIT;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.OUTPATIENT;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.response;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.GET;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.POST;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.PUT;

final class OutpatientClinicalOpenApi {
    private static final String PRESCRIPTIONS = OUTPATIENT + "/room-encounters/{encounterId}/prescriptions";
    private static final String PRESCRIPTION = PRESCRIPTIONS + "/{prescriptionId}";
    private static final String VISIT = OUTPATIENT + "/visits/{visitId}";
    private static final OperationDocumentation.Response ROOM_MISSING =
            response(404, "Paid room, medication or prescription unavailable in the caller's scope");
    private static final OperationDocumentation.Response PRESCRIPTION_CONFLICT =
            response(409, "Prescription state, room state, empty draft, or revision conflict");

    private OutpatientClinicalOpenApi() {
    }

    public static void document(OperationDocumentation api) {
        api.describe(
                POST,
                OUTPATIENT + "/cashier/visits/lookup",
                "Find open or settled cashier visits by exact medical record number",
                response(200, "Visit page in the selected scope, with available review actions"),
                BAD_REQUEST,
                response(403, "Active cashier assignment required")
        );

        api.describe(
                GET,
                VISIT + "/settlement-review",
                "Review cashier settlement, original allocations and closure blockers",
                response(200, "Current settlement breakdown or committed outcome"), BAD_REQUEST,
                response(403, "Active cashier assignment required"),
                response(404, "Paid managed visit unavailable")
        );

        api.describe(
                POST,
                VISIT + "/settlement",
                "Confirm the reviewed cashier settlement",
                response(200, "Exact committed settlement replayed"),
                response(201, "Settlement and any balancing movement posted"), BAD_REQUEST,
                response(403, "Active cashier assignment required"),
                response(404, "Paid managed visit unavailable"),
                response(409, "Settlement blocked, stale, already posted, or movement unconfirmed")
        );

        api.describe(
                GET,
                OUTPATIENT + "/medications",
                "Search active medications as DOCTOR",
                response(200, "Medication identities and current catalog display fields"), BAD_REQUEST,
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                GET,
                PRESCRIPTIONS,
                "List prescriptions for the assigned paid room",
                response(200, "Authorized room prescriptions"), BAD_REQUEST, ROOM_MISSING,
                response(409, "Physician profile is ineligible for prescribing"), DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                POST,
                PRESCRIPTIONS,
                "Create a prescription draft in the assigned room",
                response(200, "Original draft request replayed"), response(201, "Prescription draft created"),
                BAD_REQUEST, ROOM_MISSING, PRESCRIPTION_CONFLICT, DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                GET,
                PRESCRIPTION,
                "Read a prescription from the assigned room",
                response(200, "Prescription with snapshotted medication and instructions"), BAD_REQUEST,
                ROOM_MISSING, response(409, "Physician profile is ineligible for prescribing"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                PUT,
                PRESCRIPTION,
                "Edit an unsigned draft at the expected revision",
                response(200, "Draft updated"), BAD_REQUEST, ROOM_MISSING, PRESCRIPTION_CONFLICT,
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                POST,
                PRESCRIPTION + "/signature",
                "Sign a reviewed nonempty room prescription",
                response(200, "Signed prescription or identical signature replay"), BAD_REQUEST, ROOM_MISSING,
                PRESCRIPTION_CONFLICT, DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                POST,
                PRESCRIPTION + "/discard",
                "Discard an unsigned room draft with a reason",
                response(200, "Discarded prescription"), BAD_REQUEST, ROOM_MISSING, PRESCRIPTION_CONFLICT,
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                POST,
                PRESCRIPTION + "/replacement",
                "Replace a signed prescription and retain its original",
                response(200, "Original replacement replayed"), response(201, "Signed replacement created"),
                BAD_REQUEST, ROOM_MISSING, PRESCRIPTION_CONFLICT, DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                GET,
                VISIT + "/finalization-review",
                "Review visit outcomes and authorized clinical evidence",
                response(200, "Visit review, blockers and an authorized review token"), BAD_REQUEST,
                response(404, "Paid visit unavailable or outside physician scope"), DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                POST,
                VISIT + "/finalization",
                "Sign the reviewed visit as the doctor of its latest completed room",
                response(200, "Committed finalization replayed"), response(201, "Visit clinically finalized"),
                BAD_REQUEST, response(404, "Paid visit outside scope"),
                response(409, "Unresolved work, stale review or conflicting finalization"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                GET,
                VISIT + "/finalization",
                "Read the signed visit and its immutable reviewed evidence",
                response(200, "Finalized visit history"), BAD_REQUEST,
                response(404, "Finalization unavailable or outside signer scope"), DOCTOR_LOOKUP_LIMIT
        );
    }
}
