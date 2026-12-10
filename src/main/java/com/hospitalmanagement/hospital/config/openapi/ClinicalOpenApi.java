package com.hospitalmanagement.hospital.config.openapi;

import static io.swagger.v3.oas.models.PathItem.HttpMethod.GET;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.PATCH;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.POST;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.PUT;

import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.DOCTOR_LOOKUP_LIMIT;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.DOCTOR_REQUIRED;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.ENCOUNTERS;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.HOSPITAL;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.response;

final class ClinicalOpenApi {
    private ClinicalOpenApi() {
    }

    public static void document(OperationDocumentation api) {
        api.describe(
                GET,
                HOSPITAL + "/diagnosis-codes",
                "Search active diagnosis codes",
                response(200, "Diagnosis catalog page"),
                response(400, "Invalid request"),
                DOCTOR_REQUIRED,
                response(500, "User HTTP/transport failure"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                GET,
                HOSPITAL + "/conclusion-templates",
                "List active clinical conclusion templates by code",
                response(200, "Conclusion template page"),
                response(400, "Invalid page"),
                DOCTOR_REQUIRED,
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                GET,
                ENCOUNTERS + "/{id}/conclusion",
                "Read the currently assigned encounter's own conclusion",
                response(200, "Assigned encounter conclusion"),
                response(400, "Invalid request"),
                DOCTOR_REQUIRED,
                response(404, "Missing or out-of-scope resource"),
                response(409, "Encounter, lock or draft revision conflict"),
                response(500, "Required persistence failed"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                PUT,
                ENCOUNTERS + "/{id}/conclusion",
                "Set the encounter conclusion with an optional coded template",
                response(200, "Conclusion stored"),
                response(400, "Invalid request"),
                DOCTOR_REQUIRED,
                response(404, "Encounter outside assignment or active template not found"),
                response(409, "Encounter, lock or draft revision conflict"),
                response(500, "Required persistence failed"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                GET,
                ENCOUNTERS + "/{id}/diagnoses",
                "Read active diagnoses for an assigned encounter",
                response(200, "Active diagnoses"),
                response(400, "Invalid request"),
                DOCTOR_REQUIRED,
                response(404, "Encounter missing or outside assignment"),
                response(500, "Required audit could not be recorded"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                POST,
                ENCOUNTERS + "/{id}/diagnoses",
                "Record a diagnosis during an assigned examination",
                response(201, "Diagnosis recorded"),
                response(400, "Invalid request"),
                DOCTOR_REQUIRED,
                response(404, "Encounter or active diagnosis code not found"),
                response(409, "Duplicate code, primary or encounter conflict"),
                response(500, "Required write could not be recorded"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                GET,
                ENCOUNTERS + "/{id}/notes",
                "List visible note summaries",
                response(200, "Clinical request succeeded"),
                response(400, "Invalid request"),
                DOCTOR_REQUIRED,
                response(404, "Missing or out-of-scope resource"),
                response(409, "Encounter, lock or draft revision conflict"),
                response(500, "Required persistence failed"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                POST,
                ENCOUNTERS + "/{id}/notes",
                "Create a draft assessment or patient-reported history note",
                response(201, "Clinical request succeeded"),
                response(400, "Invalid request"),
                DOCTOR_REQUIRED,
                response(404, "Missing or out-of-scope resource"),
                response(409, "Encounter, lock or draft revision conflict"),
                response(500, "Required persistence failed"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                GET,
                ENCOUNTERS + "/{id}/notes/{noteId}",
                "Read a clinical note",
                response(200, "Clinical request succeeded"),
                response(400, "Invalid request"),
                DOCTOR_REQUIRED,
                response(404, "Missing or out-of-scope resource"),
                response(409, "Encounter, lock or draft revision conflict"),
                response(500, "Required persistence failed"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                PATCH,
                ENCOUNTERS + "/{id}/notes/{noteId}",
                "Update the reviewed draft revision",
                response(200, "Clinical request succeeded"),
                response(400, "Invalid request"),
                DOCTOR_REQUIRED,
                response(404, "Missing or out-of-scope resource"),
                response(409, "Encounter, lock or draft revision conflict"),
                response(500, "Required persistence failed"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                POST,
                ENCOUNTERS + "/{id}/notes/{noteId}/signature",
                "Sign the reviewed draft revision",
                response(200, "Clinical request succeeded"),
                response(400, "Invalid request"),
                DOCTOR_REQUIRED,
                response(404, "Missing or out-of-scope resource"),
                response(409, "Encounter, lock or draft revision conflict"),
                response(500, "Required persistence failed"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                GET,
                ENCOUNTERS + "/{id}/vitals",
                "List vital measurements",
                response(200, "Clinical request succeeded"),
                response(400, "Invalid request"),
                DOCTOR_REQUIRED,
                response(404, "Missing or out-of-scope resource"),
                response(409, "Encounter, lock or draft revision conflict"),
                response(500, "Required persistence failed"),
                DOCTOR_LOOKUP_LIMIT
        );

        api.describe(
                POST,
                ENCOUNTERS + "/{id}/vitals",
                "Record vital measurements during examination",
                response(201, "Clinical request succeeded"),
                response(400, "Invalid request"),
                DOCTOR_REQUIRED,
                response(404, "Missing or out-of-scope resource"),
                response(409, "Encounter, lock or draft revision conflict"),
                response(500, "Required persistence failed"),
                DOCTOR_LOOKUP_LIMIT
        );
    }
}
