package com.hospitalmanagement.hospital.config.openapi;

import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.BAD_REQUEST;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.OUTPATIENT;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.response;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.GET;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.POST;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.PUT;

final class PharmacyOpenApi {
    private static final String PHARMACY = OUTPATIENT + "/pharmacy";
    private static final String PRESCRIPTIONS = PHARMACY + "/visits/{visitId}/prescriptions";
    private static final String PRESCRIPTION = PRESCRIPTIONS + "/{prescriptionId}";
    private static final String CATALOG = PHARMACY + "/catalog/{medicationId}";
    private static final OperationDocumentation.Response ASSIGNMENT_REQUIRED =
            response(403, "Active pharmacy staff assignment required");
    private static final OperationDocumentation.Response NOT_FOUND =
            response(404, "Visit, prescription or receipt unavailable in the requested scope");

    private PharmacyOpenApi() {
    }

    public static void document(OperationDocumentation api) {
        api.describe(
                POST, PHARMACY + "/visits/lookup",
                "Find settled visits with signed prescriptions by exact hospital medical record number",
                response(200, "Settled visits with signed prescriptions, or an empty page"),
                BAD_REQUEST, ASSIGNMENT_REQUIRED
        );

        api.describe(
                GET, PRESCRIPTIONS,
                "List current signed prescriptions for a settled visit",
                response(200, "Signed prescriptions and dispensing status"), BAD_REQUEST,
                ASSIGNMENT_REQUIRED, NOT_FOUND, response(409, "Visit has no posted settlement")
        );
        api.describe(
                GET, PRESCRIPTION + "/review",
                "Review the price and stock for one complete prescription",
                response(200, "Purchase review with prices, total, token and item blockers"),
                BAD_REQUEST, ASSIGNMENT_REQUIRED, NOT_FOUND,
                response(409, "Visit or prescription is ineligible for purchase")
        );
        api.describe(
                POST, PRESCRIPTION + "/sale",
                "Confirm payment and fully dispense the reviewed prescription",
                response(201, "Sale and dispensing posted"),
                response(200, "Exact committed purchase replayed"),
                BAD_REQUEST, ASSIGNMENT_REQUIRED, NOT_FOUND,
                response(409, "Ineligible, already dispensed, unavailable items, stale review or request conflict")
        );
        api.describe(
                GET, PRESCRIPTION + "/sale",
                "Read the completed sale and recorded receipt prices",
                response(200, "Completed pharmacy receipt"), BAD_REQUEST, ASSIGNMENT_REQUIRED,
                NOT_FOUND, response(409, "Visit has no posted settlement")
        );
        api.describe(
                PUT, CATALOG,
                "Configure an active medication's pharmacy price and stock unit as ADMIN",
                response(200, "Configured pharmacy product"), BAD_REQUEST,
                response(403, "ADMIN role required"), response(404, "Medication unavailable"),
                response(409, "Stock unit conflicts with the configured unit")
        );
        api.describe(
                POST, CATALOG + "/stock-receipts",
                "Receive medication into an identified lot as ADMIN",
                response(201, "Stock receipt posted"), response(200, "Exact stock receipt replayed"),
                BAD_REQUEST, response(403, "ADMIN role required"),
                response(409, "Product setup, lot identity or request conflict")
        );
    }
}
