package com.hospitalmanagement.hospital.config.openapi;

import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.BAD_REQUEST;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.HOSPITAL;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.response;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.GET;

final class PatientPortalOpenApi {
    private static final String PORTAL = HOSPITAL + "/patient-portal";

    private PatientPortalOpenApi() {
    }

    public static void document(OperationDocumentation api) {
        var patientRequired = response(403, "An active PATIENT account and chart link are required");

        api.describe(
                GET,
                PORTAL + "/profile",
                "Read the authenticated patient's profile",
                response(200, "Basic demographics from the linked chart"),
                patientRequired
        );
        api.describe(
                GET,
                PORTAL + "/visits",
                "List the authenticated patient's visits",
                response(200, "Visit page ordered by creation time, newest first"),
                BAD_REQUEST,
                patientRequired
        );
        api.describe(
                GET,
                PORTAL + "/visits/{visitId}",
                "Read a visit summary within the authenticated patient's chart",
                response(200, "Room statuses and the overall signed conclusion when available"),
                BAD_REQUEST,
                patientRequired,
                response(404, "Visit unavailable in the linked chart")
        );
    }
}
