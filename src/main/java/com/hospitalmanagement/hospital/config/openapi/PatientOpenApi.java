package com.hospitalmanagement.hospital.config.openapi;

import static io.swagger.v3.oas.models.PathItem.HttpMethod.GET;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.POST;

import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.HOSPITAL;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.STAFF_REQUIRED;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.response;

final class PatientOpenApi {
    private PatientOpenApi() {
    }

    public static void document(OperationDocumentation api) {
        api.describe(
                GET,
                HOSPITAL + "/patients",
                "Search active patients",
                response(200, "Patient search results, possibly empty"),
                response(400, "Invalid filters, pagination or sort"),
                STAFF_REQUIRED,
                response(500, "Unable to record patient access")
        );

        api.describe(
                POST,
                HOSPITAL + "/patients",
                "Register a patient and optional contacts",
                response(201, "Patient registered"),
                response(400, "Invalid registration or contacts"),
                STAFF_REQUIRED,
                response(409, "Medical record number already exists")
        );

        api.describe(
                GET,
                HOSPITAL + "/patients/{id}",
                "Get active patient demographics",
                response(200, "Patient demographics"),
                response(400, "Invalid patient UUID"),
                response(403, "STAFF role required"),
                response(404, "Patient record unavailable"),
                response(500, "Unable to read patient record")
        );
    }
}
