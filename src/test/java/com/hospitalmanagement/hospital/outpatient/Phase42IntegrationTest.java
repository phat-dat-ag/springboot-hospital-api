package com.hospitalmanagement.hospital.outpatient;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named = "CLINICAL_PHASE42_TESTS", matches = "true")
@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class Phase42IntegrationTest extends ManagedOutpatientApiFixture {
    private static final String PATIENTS = "/api/v1/hospital/patients";
    private static final String TICKETS = RECEPTION + "/tickets";
    private static final String SCHEDULING = INTAKE + "/scheduling";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String url = Objects.requireNonNull(System.getenv("CLINICAL_PHASE42_JDBC_URL"));

        if (!url.matches("jdbc:postgresql://[^/]+/clinical_phase42_test(?:\\?.*)?")) {
            throw new IllegalArgumentException(
                    "Use the dedicated clinical_phase42_test database"
            );
        }

        registry.add("spring.datasource.url", () -> url);
        registry.add(
                "spring.datasource.username",
                () -> System.getenv("CLINICAL_PHASE42_DB_USER")
        );
        registry.add(
                "spring.datasource.password",
                () -> System.getenv("CLINICAL_PHASE42_DB_PASSWORD")
        );
    }

    @Test
    void findsOneChartByAllIdentifiersAndRetainsLegacyRegistration(
            CapturedOutput output
    ) throws Exception {
        Actor registrar = actor(3);
        Actor outsider = actor(3);

        String ticket = issueAndCall(registrar, "PRIORITY");
        String path = TICKETS + "/" + ticket;

        var patient = data(post(path + "/patient", registrar, Map.of("givenName", "Synthetic"))
                .andExpect(status().isCreated()));

        UUID patientId = id(patient, "id");
        String mrn = patient.get("medicalRecordNumber").asText();

        var another = data(post(path + "/patient", registrar, Map.of("givenName", "Synthetic"))
                .andExpect(status().isCreated()));

        assertThat(another.get("medicalRecordNumber").asText()).isNotEqualTo(mrn);

        var legacy = data(post(PATIENTS, registrar, Map.of(
                "medicalRecordNumber", "OLD-" + UUID.randomUUID(),
                "givenName", "Synthetic"
        )).andExpect(status().isCreated()));

        String cccd = "00" + UUID.randomUUID();
        String bhyt = "000" + UUID.randomUUID();

        lookup(path, outsider, "MRN", mrn).andExpect(status().isForbidden());
        post(path + "/patient-lookup", registrar, Map.of("type", "CCCD", "value", 123))
                .andExpect(status().isBadRequest());
        lookup(path, registrar, "CCCD", cccd).andExpect(status().isNotFound());
        update(patientId, registrar, Map.of("cccd", cccd, "bhyt", bhyt))
                .andExpect(status().isNoContent());

        lookup(path, registrar, "MRN", mrn).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(patientId.toString()));
        lookup(path, registrar, "CCCD", cccd).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(patientId.toString()));
        lookup(path, registrar, "CCCD", cccd.substring(1)).andExpect(status().isNotFound());
        lookup(path, registrar, "BHYT", bhyt).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.medicalRecordNumber").value(mrn))
                .andExpect(jsonPath("$.data.bhyt").doesNotExist());

        UUID legacyId = id(legacy, "id");
        update(legacyId, registrar, Map.of("cccd", cccd))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PATIENT_CCCD_CONFLICT"));
        update(legacyId, registrar, Map.of("bhyt", bhyt))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PATIENT_BHYT_CONFLICT"));

        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM medical_record_access_logs
                WHERE patient_id = ? AND purpose_code = 'patient_identity_verification'
                """, Long.class, patientId)).isEqualTo(3L);

        verifyPriorityVisit(path, registrar, patientId, "BHYT");

        String serviceTicket = issueAndCall(registrar, "PRIORITY");
        verifyPriorityVisit(TICKETS + "/" + serviceTicket, registrar, legacyId, "SERVICE");

        assertThat(output.getAll()).doesNotContain(cccd, bhyt);
    }

    @Test
    void concurrentCreatesAndUpdatesRespectBothIdentityConstraints() throws Exception {
        Actor first = actor(3);
        Actor second = actor(3);

        String left = TICKETS + "/" + issueAndCall(first, "BHYT") + "/patient";
        String right = TICKETS + "/" + issueAndCall(second, "NON_BHYT") + "/patient";
        String cccd = "00" + UUID.randomUUID();
        String bhyt = "00" + UUID.randomUUID();

        var registration = Map.of(
                "givenName", "Synthetic",
                "identifiers", Map.of("cccd", cccd)
        );

        assertThat(race(
                () -> post(left, first, registration).andReturn().getResponse().getStatus(),
                () -> post(right, second, registration).andReturn().getResponse().getStatus()
        )).containsExactlyInAnyOrder(201, 409);

        UUID leftId = id(data(post(left, first, Map.of("givenName", "Synthetic"))
                .andExpect(status().isCreated())), "id");
        UUID rightId = id(data(post(right, second, Map.of("givenName", "Synthetic"))
                .andExpect(status().isCreated())), "id");

        assertThat(race(
                () -> update(leftId, first, Map.of("bhyt", bhyt))
                        .andReturn().getResponse().getStatus(),
                () -> update(rightId, second, Map.of("bhyt", bhyt))
                        .andReturn().getResponse().getStatus()
        )).containsExactlyInAnyOrder(204, 409);
    }

    @Test
    void editingPlannedSchedulePreservesManualEncounterAssignment() throws Exception {
        Actor admin = actor(5);
        Actor registrar = actor(3);
        Actor operator = actor(3);

        var actual = doctor();
        var replacement = doctor();

        UUID room = room(operator);
        UUID department = createCatalog(admin, "/departments", "General medicine");
        UUID shift = createCatalog(admin, "/shifts", "Early clinic");

        send(put(SCHEDULING + "/rooms/" + room + "/department"), admin,
                Map.of("departmentId", department)).andExpect(status().isOk());
        send(put(SCHEDULING + "/doctors/" + actual.id() + "/departments/" + department),
                admin, null).andExpect(status().isNoContent());
        get(SCHEDULING + "/doctors/" + actual.id() + "/departments", operator)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(department.toString()));
        get(SCHEDULING + "/doctors?departmentId=" + department, admin)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(actual.id().toString()));

        String assignments = SCHEDULING + "/assignments";
        LocalDate date = LocalDate.of(2041, 1, 2);

        var input = schedule(actual.id(), room, shift, date);

        post(assignments, operator, input).andExpect(status().isForbidden());
        post(assignments, admin, schedule(actual.id(), room, UUID.randomUUID(), date))
                .andExpect(status().isNotFound());

        UUID assignment = id(data(post(assignments, admin, input)
                .andExpect(status().isCreated())), "id");
        post(assignments, admin, input).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUTPATIENT_SCHEDULE_CONFLICT"));

        String query = assignments + "?date=" + date + "&shiftId=" + shift + "&roomId=" + room;
        get(query, operator).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].doctorId").value(actual.id().toString()));
        get(query + "&offset=1", operator).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());

        String reception = issueAndCall(registrar, "PRIORITY");

        var paid = pay(registrar, cashier(), reception, List.of(room), "SERVICE");

        UUID encounter = id(roomFrom(paid, room), "encounterId");
        call(room, operator);

        var progress = data(get(INTAKE + "/visits/" + id(paid, "id") + "/progress", registrar)
                .andExpect(status().isOk()));

        String updatedAt = progress.get("rooms").get(0).get("updatedAt").asText();
        send(put(ROOM_CARE + encounter + "/physician"), operator, Map.of(
                "doctorId", actual.id(), "expectedUpdatedAt", updatedAt
        )).andExpect(status().isOk());

        post(ROOM_CARE + encounter + "/arrival", operator, null).andExpect(status().isOk());
        post(ROOM_CARE + encounter + "/start", actual.actor(), null).andExpect(status().isOk());

        var state = jdbc.queryForMap("""
                SELECT doctor_id, started_at, updated_at FROM medical_encounters WHERE id = ?
                """, encounter);

        send(put(assignments + "/" + assignment), admin,
                schedule(replacement.id(), room, shift, date)).andExpect(status().isOk());
        get(query, operator).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].doctorId").value(replacement.id().toString()));

        assertThat(jdbc.queryForMap("""
                SELECT doctor_id, started_at, updated_at FROM medical_encounters WHERE id = ?
                """, encounter)).isEqualTo(state);

        post(assignments, admin, input).andExpect(status().isCreated());
        get(query + "&size=1", operator).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.nextOffset").value(1));
    }

    private ResultActions lookup(
            String path,
            Actor actor,
            String type,
            String value
    ) throws Exception {
        return post(path + "/patient-lookup", actor, Map.of("type", type, "value", value));
    }

    private ResultActions update(
            UUID patientId,
            Actor actor,
            Map<String, String> identifiers
    ) throws Exception {
        return send(patch(PATIENTS + "/" + patientId + "/identifiers"), actor, identifiers);
    }

    private void verifyPriorityVisit(
            String path,
            Actor registrar,
            UUID patient,
            String category
    ) throws Exception {
        UUID room = room(registrar);
        var visit = data(post(path + "/visit", registrar, Map.of(
                "patientId", patient, "paymentCategory", category, "roomIds", List.of(room)
        )).andExpect(status().isCreated()));

        String payment = INTAKE + "/visits/" + id(visit, "id") + "/examination-payment";
        var confirmation = MockMvcRequestBuilders.post(payment)
                .header("Idempotency-Key", UUID.randomUUID());
        send(confirmation, cashier(), Map.of(
                "quoteToken", visit.get("quote").get("token").asText(), "method", "CASH"
        )).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.paymentCategory").value(category));
    }

    private UUID createCatalog(
            Actor admin,
            String path,
            String name
    ) throws Exception {
        return id(data(post(SCHEDULING + path, admin, Map.of(
                "code", UUID.randomUUID().toString(), "name", name
        )).andExpect(status().isCreated())), "id");
    }

    private static Map<String, Object> schedule(
            UUID doctor,
            UUID room,
            UUID shift,
            LocalDate date
    ) {
        return Map.of(
                "doctorId", doctor,
                "roomId", room,
                "shiftId", shift,
                "date", date
        );
    }
}
