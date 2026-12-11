package com.hospitalmanagement.hospital.config.openapi;

import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.BAD_REQUEST;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.response;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.DELETE;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.GET;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.POST;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.PUT;

final class AdminAccessOpenApi {
    private static final String ADMIN = "/api/v1/hospital/admin";
    private static final String ACCOUNT = ADMIN + "/accounts/{accountId}";

    private AdminAccessOpenApi() {
    }

    public static void document(OperationDocumentation api) {
        var adminRequired = response(403, "Active administrator required");
        var refreshedAccess = response(200, "Current account assignments and linked doctor profile");

        api.describe(
                GET,
                ACCOUNT + "/access",
                "Read an account's active operational assignments and doctor profile",
                refreshedAccess,
                adminRequired
        );
        api.describe(
                GET,
                ADMIN + "/access-options",
                "List assignable rooms, services or unlinked doctor profiles",
                response(200, "Page of eligible options with a next cursor"),
                BAD_REQUEST,
                adminRequired
        );
        api.describe(
                POST,
                ACCOUNT + "/assignments",
                "Grant a staff assignment or replace a service verification grant",
                refreshedAccess,
                BAD_REQUEST,
                adminRequired,
                response(404, "Scope unavailable"),
                response(409, "Account ineligible or assignment changed")
        );
        api.describe(
                DELETE,
                ACCOUNT + "/assignments/{assignmentId}",
                "End an active operational assignment for this account",
                refreshedAccess,
                adminRequired,
                response(404, "Active assignment not found for this account"),
                response(409, "Assignment changed")
        );
        api.describe(
                PUT,
                ACCOUNT + "/doctor-profile",
                "Link an existing unassigned doctor profile to an eligible doctor account",
                refreshedAccess,
                BAD_REQUEST,
                adminRequired,
                response(409, "Account or profile already linked or profile unavailable")
        );
    }
}
