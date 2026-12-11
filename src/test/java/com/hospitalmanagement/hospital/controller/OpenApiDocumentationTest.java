package com.hospitalmanagement.hospital.controller;

import com.hospitalmanagement.hospital.doctor.repository.DoctorRepository;
import com.hospitalmanagement.hospital.encounter.clinical.repository.ClinicalDocumentationRepository;
import com.hospitalmanagement.hospital.encounter.clinical.service.ClinicalDocumentationService;
import com.hospitalmanagement.hospital.encounter.clinical.repository.DiagnosisRepository;
import com.hospitalmanagement.hospital.doctor.repository.impl.DoctorCandidatesRepositoryImpl;
import com.hospitalmanagement.hospital.encounter.repository.EncounterReadRepository;
import com.hospitalmanagement.hospital.encounter.repository.MedicalEncounterRepository;
import com.hospitalmanagement.hospital.encounter.service.EncounterReadService;
import com.hospitalmanagement.hospital.encounter.service.EncounterRegistrationService;
import com.hospitalmanagement.hospital.encounter.service.EncounterAccess;
import com.hospitalmanagement.hospital.encounter.repository.EncounterRegistrationStore;
import com.hospitalmanagement.hospital.encounter.service.EncounterStatusService;
import com.hospitalmanagement.hospital.outpatient.access.WorkspaceGrantsService;
import com.hospitalmanagement.hospital.outpatient.access.AdminAccessDtos.Grant;
import com.hospitalmanagement.hospital.outpatient.access.WorkspaceGrantsService.WorkspaceGrants;
import com.hospitalmanagement.hospital.patient.service.PatientDemographicsService;
import com.hospitalmanagement.hospital.patient.service.PatientSearchService;
import com.hospitalmanagement.hospital.patient.service.PatientService;
import com.hospitalmanagement.hospital.patient.repository.PatientRepository;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.BDDMockito.given;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(
        properties = "spring.autoconfigure.exclude=" +
                "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration," +
                "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration," +
                "org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration"
)
@MockitoBean(types = {
        ClinicalDocumentationRepository.class,
        DiagnosisRepository.class,
        ClinicalDocumentationService.class,
        DoctorRepository.class,
        DoctorCandidatesRepositoryImpl.class,
        EncounterRegistrationService.class,
        EncounterRegistrationStore.class,
        EncounterReadRepository.class,
        EncounterReadService.class,
        EncounterAccess.class,
        MedicalEncounterRepository.class,
        PatientRepository.class,
        JdbcClient.class
})
@AutoConfigureMockMvc
class OpenApiDocumentationTest {
    @MockitoBean
    private PatientSearchService patientSearchService;

    @MockitoBean
    private PatientDemographicsService patientDemographicsService;

    @MockitoBean
    private EncounterStatusService encounterStatusService;

    @MockitoBean
    private PatientService patientService;

    @MockitoBean
    private WorkspaceGrantsService workspaceGrantsService;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void documentsAdministrationAndDeniesStaffBeforeReadingAssignments() throws Exception {
        String admin = "$.paths['/api/v1/hospital/admin";
        String account = admin + "/accounts/{accountId}";

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(admin + "/access-options'].get.responses['200']").exists())
                .andExpect(jsonPath(account + "/access'].get.responses['403']").exists())
                .andExpect(jsonPath(account + "/assignments'].post.responses['409']").exists())
                .andExpect(jsonPath(account + "/assignments/{assignmentId}'].delete").exists())
                .andExpect(jsonPath(account + "/doctor-profile'].put").exists());

        var access = get("/api/v1/hospital/admin/accounts/{accountId}/access", UUID.randomUUID())
                .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_STAFF")));

        mockMvc.perform(access).andExpect(status().isForbidden());

        Grant cashier = objectMapper.readValue("{\"kind\":\"CASHIER\"}", Grant.class);

        assertThat(cashier.canVerify()).isFalse();
    }

    @Test
    void phaseSixDocumentsPharmacyQuotePurchaseReceiptAndSetup() throws Exception {
        String pharmacy = "$.paths['/api/v1/hospital/outpatient/pharmacy";
        String prescription = pharmacy + "/visits/{visitId}/prescriptions/{prescriptionId}";
        String sale = prescription + "/sale']";

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(prescription + "/review'].get.responses['200']").exists())
                .andExpect(jsonPath(sale + ".get.responses['200']").exists())
                .andExpect(jsonPath(sale + ".post.responses['201']").exists())
                .andExpect(jsonPath(pharmacy + "/catalog/{medicationId}/stock-receipts'].post")
                        .exists())
                .andExpect(jsonPath("$.components.schemas.ConfirmPurchase.properties.reviewToken")
                        .exists());
    }

    @Test
    void phaseFiveDocumentsCashierReviewAndConfirmation() throws Exception {
        String visit = "$.paths['/api/v1/hospital/outpatient/visits/{visitId}";

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(visit + "/settlement-review'].get.responses['200']").exists())
                .andExpect(jsonPath(visit + "/settlement'].post.responses['201']").exists())
                .andExpect(jsonPath(visit + "/ancillary-deposits'].post.responses['409']").exists())
                .andExpect(jsonPath("$.components.schemas.ConfirmSettlement.properties.reviewToken")
                        .exists())
                .andExpect(jsonPath("$.components.schemas.SettlementReview.properties.breakdown")
                        .exists());
    }

    @Test
    void phase43DocumentsTheRoomAndChartContracts() throws Exception {
        String root = "$.paths['/api/v1/hospital";
        String room = root + "/outpatient/room-encounters/{encounterId}";
        String templates = root + "/conclusion-templates'].get";

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(room + "/pause'].post.requestBody.required").value(true))
                .andExpect(jsonPath(room + "/resume'].post.responses['409']").exists())
                .andExpect(jsonPath(templates + ".responses['200'].content").exists())
                .andExpect(jsonPath("$.components.schemas.PauseRoom.properties.orderIds").exists())
                .andExpect(jsonPath("$.components.schemas.AwaitedResults.properties.readyToResume")
                        .exists())
                .andExpect(jsonPath("$.components.schemas.UpdateConclusion.properties.templateCode")
                        .exists());
    }

    @Test
    void phase42DocumentsIdentityAndRosterRoutes() throws Exception {
        String paths = "$.paths['/api/v1/hospital";
        String reception = paths + "/outpatient/reception/tickets/{ticketId}";
        String assignments = paths + "/outpatient/scheduling/assignments";

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(reception + "/patient-lookup'].post.responses.200").exists())
                .andExpect(jsonPath(reception + "/patient'].post.responses.201").exists())
                .andExpect(jsonPath(paths + "/patients/{patientId}/identifiers']"
                        + ".patch.responses.409").exists())
                .andExpect(jsonPath(assignments + "'].get.responses.200").exists())
                .andExpect(jsonPath(assignments + "'].post.responses.409").exists())
                .andExpect(jsonPath(assignments + "/{assignmentId}'].put.responses.200").exists());
    }

    @Test
    void patientRegistrationDocumentsCreatedConflictAndLowercaseEnums() throws Exception {
        String operation = "$.paths['/api/v1/hospital/patients'].post";
        String request = "$.components.schemas.RegisterPatientRequest.properties";
        String contact = "$.components.schemas.ContactRequest.properties";

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(operation + ".responses['201']").exists())
                .andExpect(jsonPath(operation + ".responses['403'].description")
                        .value(startsWith("STAFF authority required")))
                .andExpect(jsonPath(operation + ".responses['409']").exists())
                .andExpect(jsonPath(operation + ".security[0].bearerAuth").isArray())
                .andExpect(jsonPath(request + ".sexAtBirth.enum")
                        .value(containsInAnyOrder("female", "male", "intersex", "unknown")))
                .andExpect(jsonPath(contact + ".contactType.enum")
                        .value(containsInAnyOrder("self", "emergency", "guardian")));
    }

    @Test
    void patientSearchDocumentsFiltersPaginationAndAccessLoggingFailure() throws Exception {
        String operation = "$.paths['/api/v1/hospital/patients'].get";

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(operation + ".responses['200']").exists())
                .andExpect(jsonPath(operation + ".responses['400']").exists())
                .andExpect(jsonPath(operation + ".responses['403'].description")
                        .value(startsWith("STAFF authority required")))
                .andExpect(jsonPath(operation + ".responses['500']").exists())
                .andExpect(jsonPath(operation + ".security[0].bearerAuth").isArray())
                .andExpect(jsonPath(operation + ".parameters[*].name").value(containsInAnyOrder(
                        "medicalRecordNumber", "name", "dateOfBirth", "page", "size", "sort"
                )))
                .andExpect(jsonPath("$.components.schemas.PatientSearchResponse.properties.items")
                        .exists());
    }

    @Test
    void patientDemographicsDocumentsBearerAuthAndFailureResponses() throws Exception {
        String operation = "$.paths['/api/v1/hospital/patients/{id}'].get";

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(operation + ".parameters[0].name").value("id"))
                .andExpect(jsonPath(operation + ".parameters[0].required").value(true))
                .andExpect(jsonPath(operation + ".responses['200']").exists())
                .andExpect(jsonPath(operation + ".responses['403']").exists())
                .andExpect(jsonPath(operation + ".responses['404']").exists())
                .andExpect(jsonPath(operation + ".responses['500']").exists())
                .andExpect(jsonPath(operation + ".security[0].bearerAuth").isArray());
    }

    @Test
    void encounterStatusDocumentsLifecycleConflictsAndLowercaseStates() throws Exception {
        String operation = "$.paths['/api/v1/hospital/encounters/{id}/status'].patch";
        String request = "$.components.schemas.ChangeEncounterStatusRequest.properties";

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(operation + ".responses['200']").exists())
                .andExpect(jsonPath(operation + ".responses['400']").exists())
                .andExpect(jsonPath(operation + ".responses['401']").exists())
                .andExpect(jsonPath(operation + ".responses['403']").exists())
                .andExpect(jsonPath(operation + ".responses['404']").exists())
                .andExpect(jsonPath(operation + ".responses['409']").exists())
                .andExpect(jsonPath(operation + ".responses['500']").exists())
                .andExpect(jsonPath(operation + ".responses['502']").doesNotExist())
                .andExpect(jsonPath(operation + ".responses['503'].description")
                        .value("Hospital's doctor account lookup capacity is exhausted"))
                .andExpect(jsonPath(operation + ".security[0].bearerAuth").isArray())
                .andExpect(jsonPath(request + ".status.enum").value(containsInAnyOrder(
                        "scheduled", "arrived", "in_progress",
                        "completed", "cancelled", "entered_in_error"
                )));
    }

    @Test
    void swaggerAndOpenApiArePublic() throws Exception {
        mockMvc.perform(get("/swagger-ui/index.html"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.info.title").value("Hospital Management API"))
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.type").value("http"))
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.scheme").value("bearer"))
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.bearerFormat").value("JWT"))
                .andExpect(jsonPath("$.paths['/api/v1/hospital/technical/users/{id}'].get.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/hospital/technical/jwks'].get.security[0].bearerAuth").isArray());
    }

    @Test
    void generatedOperationsHaveSummariesAndResponseDescriptions() throws Exception {
        byte[] document = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();

        var paths = objectMapper.readTree(document).path("paths");

        assertThat(paths.properties()).isNotEmpty();

        for (var path : paths.properties()) {
            for (var entry : path.getValue().properties()) {
                var operation = entry.getValue();

                if (!operation.has("operationId")) {
                    continue;
                }

                String route = entry.getKey() + " " + path.getKey();

                assertThat(operation.path("summary").asString()).as(route).isNotBlank();

                var responses = operation.path("responses").properties();

                assertThat(responses).as(route).isNotEmpty();
                assertThat(responses).as(route).allSatisfy(response ->
                        assertThat(response.getValue().path("description").asString()).isNotBlank()
                );
            }
        }

        String output = System.getProperty("hospital.openapi.snapshot");

        if (output != null) {
            Files.write(Path.of(output), document);
        }
    }

    @Test
    void managedResponsesUseGeneratedSuccessSchemasAndOptionalErrorContent() throws Exception {
        String intake = "$.paths['/api/v1/hospital/outpatient";
        String pay = intake + "/visits/{visitId}/examination-payment'].post.responses";
        String call = intake + "/reception/calls'].post.responses";

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(pay + "['200'].content").exists())
                .andExpect(jsonPath(pay + "['201'].content").exists())
                .andExpect(jsonPath(pay + "['500'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/APIResponseVoid"))
                .andExpect(jsonPath("$.components.schemas.APIResponseVoid.properties.data")
                        .doesNotExist())
                .andExpect(jsonPath(call + "['204']").exists())
                .andExpect(jsonPath(call + "['204'].content").doesNotExist());
    }

    @Test
    void phaseFourDocumentsPrescriptionAndFinalizationCommands() throws Exception {
        String outpatient = "$.paths['/api/v1/hospital/outpatient";
        String sign = outpatient + "/room-encounters/{encounterId}/prescriptions/{prescriptionId}"
                + "/signature'].post";
        String finalize = outpatient + "/visits/{visitId}/finalization'].post";
        String catalog = outpatient + "/ancillary/catalog'].get";

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(sign + ".security[0].bearerAuth").isArray())
                .andExpect(jsonPath(sign + ".requestBody.required").value(true))
                .andExpect(jsonPath(sign + ".responses['409'].content['application/json']").exists())
                .andExpect(jsonPath(finalize + ".security[0].bearerAuth").isArray())
                .andExpect(jsonPath(finalize + ".responses['200']").exists())
                .andExpect(jsonPath(finalize + ".responses['201'].content").exists())
                .andExpect(jsonPath(catalog + ".operationId").value("catalog"));
    }

    @Test
    void phaseSixOneDocumentsDepartureWorkStartAndSettlementConfirmation() throws Exception {
        String outpatient = "$.paths['/api/v1/hospital/outpatient";
        String departure = outpatient + "/room-encounters/{encounterId}/departure'].post";
        String workStart = outpatient + "/ancillary/services/{serviceId}/orders/{orderId}"
                + "/work-start'].post";
        String settlement = outpatient + "/visits/{visitId}/settlement'].post";

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(departure + ".security[0].bearerAuth").isArray())
                .andExpect(jsonPath(departure + ".requestBody.required").value(true))
                .andExpect(jsonPath(departure + ".responses['409']").exists())
                .andExpect(jsonPath(workStart + ".security[0].bearerAuth").isArray())
                .andExpect(jsonPath(workStart + ".responses['200']").exists())
                .andExpect(jsonPath(settlement + ".responses['409']").exists())
                .andExpect(jsonPath("$.components.schemas.DepartRoom.required")
                        .value(containsInAnyOrder("reason", "clinicalNote")))
                .andExpect(jsonPath("$.components.schemas.ConfirmSettlement.properties"
                        + ".movementConfirmed.type").value("boolean"));
    }

    @Test
    void workspaceGrantsUsesOnlyTheAuthenticatedStaffSubject() throws Exception {
        String path = "/api/v1/hospital/outpatient/workspace-grants";
        UUID actor = UUID.randomUUID();
        given(workspaceGrantsService.findGrants(actor))
                .willReturn(new WorkspaceGrants(true, false, true));

        mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(path).with(jwt()
                        .authorities(new SimpleGrantedAuthority("ROLE_DOCTOR"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(path).param("userId", UUID.randomUUID().toString()).with(jwt()
                        .jwt(token -> token.subject(actor.toString()))
                        .authorities(new SimpleGrantedAuthority("ROLE_STAFF"))))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.roomCoordination").value(true))
                .andExpect(jsonPath("$.data.cashier").value(false))
                .andExpect(jsonPath("$.data.pharmacy").value(true))
                .andExpect(jsonPath("$.data.length()").value(3));
    }

    @Test
    void outpatientOperatorEntryPointsHaveBearerSecurityAndDocumentTheirInputs() throws Exception {
        String outpatient = "$.paths['/api/v1/hospital/outpatient";
        String cashier = outpatient + "/cashier/visits/lookup'].post";
        String pharmacy = outpatient + "/pharmacy/visits/lookup'].post";
        String doctor = outpatient + "/room-encounters/assigned'].get";
        String grants = outpatient + "/ancillary/service-grants'].get";
        String workspaceGrants = outpatient + "/workspace-grants'].get";

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(cashier + ".security[0].bearerAuth").isArray())
                .andExpect(jsonPath(cashier + ".requestBody.required").value(true))
                .andExpect(jsonPath(pharmacy + ".security[0].bearerAuth").isArray())
                .andExpect(jsonPath(pharmacy + ".requestBody.required").value(true))
                .andExpect(jsonPath(doctor + ".security[0].bearerAuth").isArray())
                .andExpect(jsonPath(doctor + ".parameters[*].name")
                        .value(containsInAnyOrder("after", "size")))
                .andExpect(jsonPath(grants + ".security[0].bearerAuth").isArray())
                .andExpect(jsonPath(grants + ".parameters[*].name")
                        .value(containsInAnyOrder("after", "size")))
                .andExpect(jsonPath(workspaceGrants + ".security[0].bearerAuth").isArray())
                .andExpect(jsonPath(workspaceGrants + ".parameters").doesNotExist())
                .andExpect(jsonPath(workspaceGrants + ".responses['403']").exists())
                .andExpect(jsonPath("$.components.schemas.WorkspaceGrants.properties"
                        + ".roomCoordination.type").value("boolean"))
                .andExpect(jsonPath("$.components.schemas.VisitLookupRequest.required")
                        .value(containsInAnyOrder("medicalRecordNumber")));
    }

    @Test
    void missingManagedPaymentKeyUsesTheDocumentedGenericError() throws Exception {
        mockMvc.perform(post("/api/v1/hospital/outpatient/visits/{visitId}/examination-payment",
                        "10000000-0000-4000-8000-000000000001")
                        .with(jwt()
                                .jwt(token -> token.subject("10000000-0000-4000-8000-000000000002"))
                                .authorities(new SimpleGrantedAuthority("ROLE_STAFF")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "quoteToken": "%s",
                                  "method": "CASH"
                                }
                                """.formatted("a".repeat(64))))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_SERVER_ERROR"));
    }
}
