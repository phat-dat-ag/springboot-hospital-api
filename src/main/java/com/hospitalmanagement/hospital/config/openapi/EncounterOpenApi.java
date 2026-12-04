package com.hospitalmanagement.hospital.config.openapi;

import static io.swagger.v3.oas.models.PathItem.HttpMethod.GET;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.PATCH;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.POST;

import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.DOCTOR_LOOKUP_LIMIT;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.ENCOUNTERS;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.HOSPITAL;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.STAFF_REQUIRED;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.response;

final class EncounterOpenApi {
    private EncounterOpenApi() {
    }

    public static void document(OperationDocumentation api) {
        api.describe(
                GET,
                HOSPITAL + "/doctors",
                "Search verified eligible outpatient doctors as STAFF",
                response(200, "Verified results and optional next cursor"),
                response(400, "Invalid search parameters or User identity response"),
                STAFF_REQUIRED,
                response(500, "User HTTP/transport failure"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                GET,
                ENCOUNTERS,
                "Read the clinic reception queue as STAFF",
                response(200, "Reception queue"),
                response(400, "Invalid filter or page"),
                STAFF_REQUIRED,
                response(500, "Unable to record encounter access")
        );

        api.describe(
                POST,
                ENCOUNTERS,
                "Register an outpatient encounter as STAFF",
                response(200, "Previously committed registration replayed"),
                response(201, "New encounter registered"),
                response(400, "Invalid input, idempotency key, schedule or User identity response"),
                STAFF_REQUIRED,
                response(404, "Patient or doctor unavailable"),
                response(409, "Registration conflicts with current data"),
                response(500, "Registration write or User HTTP/transport failure"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                GET,
                ENCOUNTERS + "/assigned",
                "Read the authenticated DOCTOR's assigned queue",
                response(200, "Assigned queue"),
                response(400, "Invalid filter, page or User identity response"),
                response(403, "Active doctor identity required"),
                response(500, "Access audit or User HTTP/transport failure"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                GET,
                ENCOUNTERS + "/{id}",
                "Read operational details as STAFF or the assigned DOCTOR",
                response(200, "Operational encounter details"),
                response(400, "Invalid encounter ID or User identity response"),
                response(403, "Active authorized identity required"),
                response(404, "Missing or out-of-scope encounter"),
                response(500, "Access audit or User HTTP/transport failure"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                PATCH,
                ENCOUNTERS + "/{id}/status",
                "Change encounter status",
                response(200, "Status changed"),
                response(400, "Invalid status input or User identity response"),
                response(403, "Action requires an authorized actor"),
                response(404, "Encounter not found"),
                response(409, "Stale state, lock or completion conflict"),
                response(500, "Persistence or User HTTP/transport failure"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                GET,
                ENCOUNTERS + "/{id}/status-history",
                "Read the assigned encounter's status chronology",
                response(200, "Encounter status history"),
                response(400, "Invalid cursor, page or User identity response"),
                response(404, "Missing or out-of-scope encounter"),
                response(500, "Access audit or User HTTP/transport failure"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                GET,
                HOSPITAL + "/patients/{id}/encounters",
                "List the verified doctor's completed visits with this patient",
                response(200, "Completed encounters in the caller's scope"),
                response(400, "Invalid cursor, page or User identity response"),
                response(404, "No patient chart in the caller's scope"),
                response(500, "Access audit or User HTTP/transport failure"),
                DOCTOR_LOOKUP_LIMIT
        );
    }
}
