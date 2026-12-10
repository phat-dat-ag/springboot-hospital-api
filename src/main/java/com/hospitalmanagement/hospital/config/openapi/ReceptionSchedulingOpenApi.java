package com.hospitalmanagement.hospital.config.openapi;

import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.BAD_REQUEST;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.HOSPITAL;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.OUTPATIENT;
import static com.hospitalmanagement.hospital.config.openapi.OperationDocumentation.response;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.DELETE;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.GET;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.PATCH;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.POST;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.PUT;

final class ReceptionSchedulingOpenApi {
    private static final String TICKET = OUTPATIENT + "/reception/tickets/{ticketId}";
    private static final String SCHEDULING = OUTPATIENT + "/scheduling";
    private static final String ASSIGNMENTS = SCHEDULING + "/assignments";
    private static final String AFFILIATIONS = SCHEDULING + "/doctors/{doctorId}/departments";

    private ReceptionSchedulingOpenApi() {
    }

    public static void document(OperationDocumentation api) {
        documentPatientIdentity(api);
        documentScheduling(api);
    }

    private static void documentPatientIdentity(OperationDocumentation api) {
        api.describe(POST, TICKET + "/patient-lookup", "Find a patient for a claimed ticket",
                response(200, "Active chart demographics"), BAD_REQUEST,
                response(404, "Ticket or active patient missing"),
                response(409, "Ticket is no longer available for identification"));
        api.describe(POST, TICKET + "/patient", "Register a chart with a hospital-issued MRN",
                response(201, "Chart and its generated MRN"), BAD_REQUEST,
                response(404, "Ticket not found"),
                response(409, "Identity already registered or ticket unavailable"));
        api.describe(PATCH, HOSPITAL + "/patients/{patientId}/identifiers",
                "Set CCCD or BHYT for an active chart as STAFF",
                response(204, "Identifiers updated"), BAD_REQUEST,
                response(404, "Active chart not found"),
                response(409, "Identifier already belongs to a patient"));
    }

    private static void documentScheduling(OperationDocumentation api) {
        api.describe(GET, SCHEDULING + "/departments", "List outpatient departments",
                response(200, "Departments"));
        api.describe(POST, SCHEDULING + "/departments", "Create a department as ADMIN",
                response(201, "Department created"), BAD_REQUEST,
                response(409, "Department code already exists"));
        api.describe(GET, SCHEDULING + "/shifts", "List configured shifts",
                response(200, "Shifts"));
        api.describe(POST, SCHEDULING + "/shifts", "Create a shift as ADMIN",
                response(201, "Shift created"), BAD_REQUEST,
                response(409, "Shift code already exists"));
        api.describe(GET, SCHEDULING + "/rooms", "List active rooms and their departments",
                response(200, "Room list"), BAD_REQUEST);
        api.describe(PUT, SCHEDULING + "/rooms/{roomId}/department", "Assign a room as ADMIN",
                response(200, "Room with assigned department"), BAD_REQUEST,
                response(404, "Active room or department missing"));
        api.describe(GET, SCHEDULING + "/doctors", "List doctor profiles for scheduling",
                response(200, "Active local profiles"), BAD_REQUEST);
        api.describe(GET, AFFILIATIONS, "List a doctor's affiliations",
                response(200, "Affiliated departments"), BAD_REQUEST,
                response(404, "Active doctor not found"));
        api.describe(PUT, AFFILIATIONS + "/{departmentId}", "Add an affiliation as ADMIN",
                response(204, "Affiliation exists"), BAD_REQUEST,
                response(404, "Active doctor or department missing"));
        api.describe(DELETE, AFFILIATIONS + "/{departmentId}", "Remove an affiliation as ADMIN",
                response(204, "Affiliation absent"), BAD_REQUEST);
        api.describe(GET, ASSIGNMENTS, "List planned assignments for a date, shift and room",
                response(200, "Matching assignments"), BAD_REQUEST);
        api.describe(POST, ASSIGNMENTS, "Create a planned assignment as ADMIN",
                response(201, "Assignment created"), BAD_REQUEST,
                response(404, "Active doctor, active room or shift missing"),
                response(409, "Duplicate planned assignment"));
        api.describe(PUT, ASSIGNMENTS + "/{assignmentId}", "Edit a planned assignment as ADMIN",
                response(200, "Assignment updated"), BAD_REQUEST,
                response(404, "Assignment or reference missing"),
                response(409, "Duplicate planned assignment"));
        api.describe(DELETE, ASSIGNMENTS + "/{assignmentId}", "Remove an assignment as ADMIN",
                response(204, "Assignment removed"), BAD_REQUEST,
                response(404, "Assignment not found"));
    }
}
