package com.hospitalmanagement.hospital.config.openapi;

import io.swagger.v3.oas.models.OpenAPI;

public final class HospitalOpenApiDocumentation {
    private HospitalOpenApiDocumentation() {
    }

    public static void customize(OpenAPI openApi) {
        if (openApi.getPaths() == null || openApi.getPaths().isEmpty()) {
            return;
        }

        var documentation = new OperationDocumentation(openApi);

        EncounterOpenApi.document(documentation);
        PatientOpenApi.document(documentation);
        PatientPortalOpenApi.document(documentation);
        ClinicalOpenApi.document(documentation);
        IntakeOpenApi.document(documentation);
        ReceptionSchedulingOpenApi.document(documentation);
        RoomCareOpenApi.document(documentation);
        AncillaryOpenApi.document(documentation);
        OutpatientClinicalOpenApi.document(documentation);
        PharmacyOpenApi.document(documentation);
        AdminAccessOpenApi.document(documentation);
        TechnicalOpenApi.document(documentation);
    }
}
