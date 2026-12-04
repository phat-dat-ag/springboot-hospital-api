package com.hospitalmanagement.hospital.config.openapi;

import static io.swagger.v3.oas.models.PathItem.HttpMethod.GET;

import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.HOSPITAL;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.response;

final class TechnicalOpenApi {
    private TechnicalOpenApi() {
    }

    public static void document(OperationDocumentation api) {
        api.describe(
                GET,
                HOSPITAL + "/technical/jwks",
                "Read the configured JWKS public keys",
                response(200, "OK"),
                response(500, "JWKS lookup failed")
        );

        api.describe(
                GET,
                HOSPITAL + "/technical/users/{id}",
                "Look up a User account",
                response(200, "OK"),
                response(400, "Invalid account ID or User response"),
                response(500, "User HTTP/transport failure")
        );
    }
}
