package com.hospitalmanagement.hospital.controller;

import com.hospitalmanagement.hospital.encounter.clinical.repository.ClinicalDocumentationRepository;
import com.hospitalmanagement.hospital.encounter.clinical.service.ClinicalDocumentationService;
import com.hospitalmanagement.hospital.encounter.clinical.repository.DiagnosisRepository;
import com.hospitalmanagement.hospital.doctor.repository.impl.DoctorCandidatesRepositoryImpl;
import com.hospitalmanagement.hospital.encounter.repository.EncounterReadRepository;
import com.hospitalmanagement.hospital.encounter.service.EncounterReadService;
import com.hospitalmanagement.hospital.encounter.service.EncounterRegistrationService;
import com.hospitalmanagement.hospital.encounter.service.EncounterAccess;
import com.hospitalmanagement.hospital.encounter.repository.EncounterRegistrationStore;
import com.hospitalmanagement.hospital.encounter.service.EncounterStatusService;
import com.hospitalmanagement.hospital.patient.service.PatientDemographicsService;
import com.hospitalmanagement.hospital.patient.service.PatientSearchService;
import com.hospitalmanagement.hospital.patient.service.PatientService;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
        DoctorCandidatesRepositoryImpl.class,
        EncounterRegistrationService.class,
        EncounterRegistrationStore.class,
        EncounterReadRepository.class,
        EncounterReadService.class,
        EncounterAccess.class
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

    @Autowired
    private MockMvc mockMvc;

    @Test
    void patientRegistrationDocumentsCreatedConflictAndLowercaseEnums() throws Exception {
        String operation = "$.paths['/api/v1/hospital/patients'].post";
        String request = "$.components.schemas.RegisterPatientRequest.properties";
        String contact = "$.components.schemas.ContactRequest.properties";

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(operation + ".responses['201']").exists())
                .andExpect(jsonPath(operation + ".responses['403'].description")
                        .value("STAFF authority required"))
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
                        .value("STAFF authority required"))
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
                .andExpect(jsonPath("$.paths['/api/v1/hospital/technical/authentication'].get.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/hospital/technical/users/{id}'].get.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/hospital/technical/jwks'].get.security[0].bearerAuth").isArray());
    }
}
