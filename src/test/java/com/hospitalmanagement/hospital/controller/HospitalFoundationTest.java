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

import static org.springframework.security.core.authority.AuthorityUtils.createAuthorityList;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.autoconfigure.exclude="
                + "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,"
                + "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration,"
                + "org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration",
        "management.endpoint.health.probes.enabled=true"
})
@MockitoBean(types = {
        ClinicalDocumentationRepository.class,
        DiagnosisRepository.class,
        ClinicalDocumentationService.class,
        DoctorCandidatesRepositoryImpl.class,
        EncounterRegistrationService.class,
        EncounterRegistrationStore.class,
        EncounterReadRepository.class, EncounterReadService.class, EncounterAccess.class
})
@AutoConfigureMockMvc
class HospitalFoundationTest {
    @MockitoBean
    private PatientSearchService patientSearchService;

    @MockitoBean
    private PatientDemographicsService patientDemographicsService;

    @MockitoBean
    private EncounterStatusService encounterStatusService;

    @MockitoBean
    private PatientService patientService;

    @Autowired
    private MockMvc mvc;

    @Test
    void readinessIsPublicWithoutExternalDatabaseInThisTest() throws Exception {
        mvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void technicalJwksEndpointRequiresAUserRole() throws Exception {
        String path = "/api/v1/hospital/technical/jwks";

        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).with(jwt().authorities(createAuthorityList("ROLE_OTHER"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void obsoleteRoutesRemainAbsent() throws Exception {
        for (String path : new String[]{
                "/api/v1/learning/me",
                "/api/v1/integration/jwks"
        }) {
            mvc.perform(get(path).with(jwt().authorities(createAuthorityList("ROLE_USER"))))
                    .andExpect(status().isNotFound());
        }
    }

    @Test
    void patientSearchRequiresAdmin() throws Exception {
        mvc.perform(get("/api/v1/hospital/patients")
                        .with(jwt().authorities(createAuthorityList("ROLE_USER"))))
                .andExpect(status().isForbidden());
    }
}
