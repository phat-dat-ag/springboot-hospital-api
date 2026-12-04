package com.hospitalmanagement.hospital.outpatient;

import com.hospitalmanagement.hospital.integration.user.client.UserServiceClient;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named = "CLINICAL_ROOM_TESTS", matches = "true")
@SpringBootTest
@AutoConfigureMockMvc
class ManagedRoomCareIntegrationTest {
    private static final String HOSPITAL = "/api/v1/hospital";
    private static final String INTAKE = HOSPITAL + "/outpatient";
    private static final String RECEPTION = INTAKE + "/reception";
    private static final String ROOMS = INTAKE + "/rooms/";
    private static final String ROOM_CARE = INTAKE + "/room-encounters/";
    private static final String CHART = HOSPITAL + "/encounters/";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private Clock clinicClock;

    @MockitoBean
    private JwtDecoder decoder;

    @MockitoBean
    private UserServiceClient accounts;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String url = Objects.requireNonNull(System.getenv("CLINICAL_ROOM_JDBC_URL"));
        if (!url.matches("jdbc:postgresql://[^/]+/clinical_room_test(?:\\?.*)?")) {
            throw new IllegalArgumentException("Use the dedicated clinical_room_test database");
        }

        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> System.getenv("CLINICAL_ROOM_DB_USER"));
        registry.add(
                "spring.datasource.password",
                () -> System.getenv("CLINICAL_ROOM_DB_PASSWORD")
        );
    }

    @BeforeEach
    void seedRates() {
        for (String category : List.of("bhyt", "service")) {
            jdbc.update("""
                    INSERT INTO examination_rates(
                        payment_category, effective_dates, unit_price_vnd, recorded_by_user_id
                    )
                    VALUES (?, daterange(?, NULL, '[)'), 50000, gen_random_uuid())
                    ON CONFLICT DO NOTHING
                    """, category, LocalDate.now(clinicClock));
        }
    }

    @Test
    void recoversOriginalTicketsAndCompletesRoomsInAnyOrder() throws Exception {
        Actor registrar = actor(3);
        Actor cashier = cashier();
        Actor roomStaff = actor(3);
        Actor outsider = actor(3);
        Doctor firstDoctor = doctor();
        Doctor replacement = doctor();
        UUID first = room(roomStaff);
        UUID second = room(roomStaff);
        UUID third = room(roomStaff);
        String reception = recoverReception(registrar, outsider);
        JsonNode visit = pay(registrar, cashier, reception, List.of(first, second, third), "BHYT");
        UUID visitId = id(visit, "id");
        JsonNode firstRoom = roomFrom(visit, first);
        JsonNode secondRoom = roomFrom(visit, second);
        JsonNode thirdRoom = roomFrom(visit, third);
        UUID firstEncounter = id(firstRoom, "encounterId");
        UUID secondEncounter = id(secondRoom, "encounterId");
        UUID thirdEncounter = id(thirdRoom, "encounterId");

        assertThat(jdbc.queryForList("""
                SELECT status FROM outpatient_ticket_events WHERE ticket_id = ?
                ORDER BY occurred_at, id
                """, String.class, UUID.fromString(reception)))
                .containsExactly("waiting", "serving", "missed", "serving", "serving", "served");
        get(RECEPTION + "/tickets/" + reception, registrar)
                .andExpect(jsonPath("$.data.status").value("served"));
        get(RECEPTION + "/tickets?queue=PRIORITY", registrar)
                .andExpect(jsonPath("$.data.items.length()").value(1));

        mvc.perform(MockMvcRequestBuilders.get(ROOMS + second + "/tickets"))
                .andExpect(status().isUnauthorized());
        get(ROOMS + second + "/tickets", outsider).andExpect(status().isForbidden());
        get(ROOMS + second + "/tickets", firstDoctor.actor()).andExpect(status().isForbidden());
        assertThat(call(second, roomStaff).get("id").asText())
                .isEqualTo(secondRoom.get("ticketId").asText());
        get(ROOMS + first + "/tickets/" + secondRoom.get("ticketId").asText(), roomStaff)
                .andExpect(status().isNotFound());

        assign(visitId, secondEncounter, roomStaff, firstDoctor);
        post(ROOM_CARE + secondEncounter + "/start", firstDoctor.actor(), null)
                .andExpect(status().isConflict());
        get(CHART + secondEncounter + "/notes", firstDoctor.actor())
                .andExpect(status().isNotFound());
        post(ROOM_CARE + secondEncounter + "/arrival", roomStaff, null)
                .andExpect(status().isOk());
        post(ROOM_CARE + secondEncounter + "/start", firstDoctor.actor(), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("in_progress"));
        get(CHART + secondEncounter + "/notes", replacement.actor())
                .andExpect(status().isNotFound());
        post(CHART + secondEncounter + "/notes", replacement.actor(),
                Map.of("content", "Synthetic unassigned write."))
                .andExpect(status().isNotFound());
        post(ROOM_CARE + secondEncounter + "/start", firstDoctor.actor(), null)
                .andExpect(status().isConflict());
        post(ROOM_CARE + secondEncounter + "/completion", firstDoctor.actor(), null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ENCOUNTER_SIGNED_ASSESSMENT_REQUIRED"));

        JsonNode firstCall = call(first, roomStaff);
        String firstTicket = ROOMS + first + "/tickets/" + firstCall.get("id").asText();
        post(ROOM_CARE + firstEncounter + "/arrival", roomStaff, null)
                .andExpect(status().isConflict());
        JsonNode missed = data(post(firstTicket + "/miss", roomStaff, ticketChange(firstCall))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("missed")));
        get(ROOMS + first + "/tickets", roomStaff)
                .andExpect(jsonPath("$.data.items[0].id").value(firstCall.get("id").asText()))
                .andExpect(jsonPath("$.data.items[0].status").value("missed"));

        JsonNode note = writeChart(secondEncounter, firstDoctor.actor(), null);
        assign(visitId, secondEncounter, roomStaff, replacement);
        get(CHART + secondEncounter + "/notes", firstDoctor.actor())
                .andExpect(status().isNotFound());
        get(CHART + secondEncounter + "/notes/" + note.get("id").asText(), replacement.actor())
                .andExpect(status().isOk());
        post(ROOM_CARE + secondEncounter + "/completion", replacement.actor(), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ticket.status").value("served"));
        get(CHART + secondEncounter + "/conclusion", replacement.actor())
                .andExpect(jsonPath("$.data.conclusion").value("Synthetic room conclusion."));
        verifyAssignmentAndOutcome(secondEncounter, roomStaff, firstDoctor, replacement);

        String ordinary = issueAndCall(registrar, "BHYT");
        JsonNode queuedVisit = pay(registrar, cashier, ordinary, List.of(first), "BHYT");
        var results = race(
                () -> post(firstTicket + "/recover", roomStaff, ticketChange(missed))
                        .andReturn().getResponse().getStatus(),
                () -> post(firstTicket + "/recover", roomStaff, ticketChange(missed))
                        .andReturn().getResponse().getStatus()
        );
        assertThat(results).containsExactlyInAnyOrder(200, 409);
        get(ROOMS + first + "/tickets/current", roomStaff)
                .andExpect(jsonPath("$.data.id").value(firstCall.get("id").asText()));
        get(ROOMS + first + "/tickets/" + roomFrom(queuedVisit, first).get("ticketId").asText(),
                roomStaff).andExpect(jsonPath("$.data.status").value("waiting"));
        post(ROOMS + first + "/calls", roomStaff, Map.of("requestId", UUID.randomUUID()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUTPATIENT_ROOM_BUSY"));

        assign(visitId, firstEncounter, roomStaff, replacement);
        post(ROOM_CARE + firstEncounter + "/arrival", roomStaff, null).andExpect(status().isOk());
        post(ROOM_CARE + firstEncounter + "/start", replacement.actor(), null)
                .andExpect(status().isOk());
        writeChart(firstEncounter, replacement.actor(), id(note, "id"));
        post(ROOM_CARE + firstEncounter + "/completion", replacement.actor(), null)
                .andExpect(status().isOk());

        get(ROOMS + third + "/tickets", roomStaff)
                .andExpect(jsonPath("$.data.items[0].status").value("waiting"));
        call(third, roomStaff);
        assign(visitId, thirdEncounter, roomStaff, replacement);
        post(ROOM_CARE + thirdEncounter + "/arrival", roomStaff, null).andExpect(status().isOk());
        post(ROOM_CARE + thirdEncounter + "/start", replacement.actor(), null)
                .andExpect(status().isOk());
        post(CHART + thirdEncounter + "/vitals", replacement.actor(),
                Map.of("measurements", Map.of("heartRateBpm", 72)))
                .andExpect(status().isCreated());
        post(ROOM_CARE + thirdEncounter + "/skip", outsider, Map.of("reason", "Patient request"))
                .andExpect(status().isForbidden());
        post(ROOM_CARE + thirdEncounter + "/skip", roomStaff, Map.of("reason", "Patient request"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("skipped"))
                .andExpect(jsonPath("$.data.ticket.status").value("cancelled"));
        post(ROOM_CARE + thirdEncounter + "/skip", roomStaff, Map.of("reason", "Patient request"))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM vital_signs WHERE encounter_id = ?
                """, Integer.class, thirdEncounter)).isEqualTo(1);

        verifyPaymentAndLastRoom(visitId, thirdEncounter, roomStaff.id());
        get(INTAKE + "/visits/" + visitId + "/progress", replacement.actor())
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.rooms.length()").value(3))
                .andExpect(jsonPath("$.data.rooms[0].clinicalConclusion").doesNotExist());
        get(INTAKE + "/visits/" + visitId + "/progress", outsider)
                .andExpect(status().isForbidden());
        get(CHART + firstEncounter, registrar).andExpect(status().isNotFound());
    }

    @Test
    void usesTheSamePaidFlowForOneRoomAndSerializesClaimsAndRevocation() throws Exception {
        Actor registrar = actor(3);
        Actor cashier = cashier();
        Actor roomStaff = actor(3);
        Actor secondOperator = actor(3);
        Doctor physician = doctor();
        UUID room = room(roomStaff);
        grant(room, secondOperator);
        String reception = issueAndCall(registrar, "NON_BHYT");
        JsonNode visit = pay(registrar, cashier, reception, List.of(room), "SERVICE");
        UUID visitId = id(visit, "id");
        UUID encounter = id(roomFrom(visit, room), "encounterId");
        String call = ROOMS + room + "/calls";
        var outcomes = race(
                () -> post(call, roomStaff, Map.of("requestId", UUID.randomUUID()))
                        .andReturn().getResponse().getStatus(),
                () -> post(call, secondOperator, Map.of("requestId", UUID.randomUUID()))
                        .andReturn().getResponse().getStatus()
        );
        assertThat(outcomes).containsExactlyInAnyOrder(200, 409);

        jdbc.update("""
                UPDATE outpatient_room_operator_assignments
                SET ended_at = clock_timestamp(), ended_by_user_id = gen_random_uuid()
                WHERE room_id = ? AND staff_user_id = ?
                """, room, secondOperator.id());
        get(ROOMS + room + "/tickets", secondOperator).andExpect(status().isForbidden());
        assign(visitId, encounter, roomStaff, physician);
        post(ROOM_CARE + encounter + "/arrival", secondOperator, null)
                .andExpect(status().isForbidden());
        post(ROOM_CARE + encounter + "/arrival", roomStaff, null).andExpect(status().isOk());
        post(ROOM_CARE + encounter + "/start", physician.actor(), null).andExpect(status().isOk());
        writeChart(encounter, physician.actor(), null);
        post(ROOM_CARE + encounter + "/completion", physician.actor(), null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("completed"));
        get(INTAKE + "/visits/" + visitId + "/progress", registrar)
                .andExpect(jsonPath("$.data.rooms.length()").value(1));
        get(ROOMS + room + "/tickets/current", roomStaff).andExpect(status().isNoContent());
    }

    private String recoverReception(Actor registrar, Actor outsider) throws Exception {
        String receptionId = issueAndCall(registrar, "PRIORITY");
        String path = RECEPTION + "/tickets/" + receptionId;
        JsonNode called = data(get(path, registrar).andExpect(status().isOk()));
        JsonNode missed = data(post(path + "/miss", registrar, ticketChange(called))
                .andExpect(status().isOk()));
        post(path + "/recover", outsider, ticketChange(missed)).andExpect(status().isForbidden());
        issue(registrar, "PRIORITY");
        JsonNode recovered = data(post(path + "/recover", registrar, ticketChange(missed))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("serving")));
        assertThat(recovered.get("number")).isEqualTo(called.get("number"));
        post(path + "/recover", registrar, ticketChange(missed)).andExpect(status().isConflict());
        return receptionId;
    }

    private JsonNode pay(
            Actor registrar,
            Actor cashier,
            String reception,
            List<UUID> rooms,
            String category
    ) throws Exception {
        JsonNode patient = data(post(HOSPITAL + "/patients", registrar, Map.of(
                "medicalRecordNumber", "RC-" + UUID.randomUUID(), "givenName", "Synthetic"
        )).andExpect(status().isCreated()));
        String registration = RECEPTION + "/tickets/" + reception + "/visit";
        JsonNode visit = data(post(registration, registrar, Map.of(
                "patientId", id(patient, "id"), "paymentCategory", category, "roomIds", rooms
        )).andExpect(status().isCreated()));
        String path = INTAKE + "/visits/" + visit.get("id").asText() + "/examination-payment";
        var request = MockMvcRequestBuilders.post(path)
                .header("Idempotency-Key", UUID.randomUUID());
        return data(send(request, cashier, Map.of(
                "quoteToken", visit.get("quote").get("token").asText(), "method", "CASH"
        )).andExpect(status().isCreated()));
    }

    private JsonNode writeChart(UUID encounter, Actor doctor, UUID foreignNote) throws Exception {
        String path = CHART + encounter;
        if (foreignNote != null) {
            get(path + "/notes/" + foreignNote, doctor).andExpect(status().isNotFound());
            send(patch(path + "/notes/" + foreignNote), doctor, Map.of(
                    "expectedRevision", "0".repeat(64), "content", "Synthetic attempt."
            )).andExpect(status().isNotFound());
        }

        post(path + "/vitals", doctor, Map.of("measurements", Map.of("heartRateBpm", 72)))
                .andExpect(status().isCreated());
        get(path + "/vitals", doctor).andExpect(jsonPath("$.data.items.length()").value(1));
        JsonNode note = data(post(path + "/notes", doctor, Map.of("content", "Synthetic note."))
                .andExpect(status().isCreated()));
        String notePath = path + "/notes/" + note.get("id").asText();
        JsonNode edited = data(send(patch(notePath), doctor, Map.of(
                "expectedRevision", note.get("revision").asText(), "content", "Reviewed note."
        )).andExpect(status().isOk()));
        post(notePath + "/signature", doctor,
                Map.of("expectedRevision", edited.get("revision").asText()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("signed"));

        UUID code = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO diagnosis_codes(id, coding_system, system_version, code, description)
                VALUES (?, 'SYNTHETIC', '1', ?, 'Synthetic code')
                """, code, code.toString());
        post(path + "/diagnoses", doctor, Map.of("diagnosisCodeId", code, "primary", true))
                .andExpect(status().isCreated());
        get(path + "/diagnoses", doctor).andExpect(jsonPath("$.data.items.length()").value(1));
        send(put(path + "/conclusion"), doctor, Map.of("conclusion", "Synthetic room conclusion."))
                .andExpect(status().isOk());
        return note;
    }

    private void assign(
            UUID visit,
            UUID encounter,
            Actor operator,
            Doctor doctor
    ) throws Exception {
        JsonNode progress = data(get(INTAKE + "/visits/" + visit + "/progress", operator)
                .andExpect(status().isOk()));
        JsonNode room = progress.get("rooms").valueStream()
                .filter(item -> encounter.equals(id(item, "encounterId")))
                .findFirst()
                .orElseThrow();
        send(put(ROOM_CARE + encounter + "/physician"), operator, Map.of(
                "doctorId", doctor.id(), "expectedUpdatedAt", room.get("updatedAt").asText()
        )).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.doctorId").value(doctor.id().toString()));
    }

    private void verifyAssignmentAndOutcome(
            UUID encounter,
            Actor staff,
            Doctor original,
            Doctor replacement
    ) {
        assertThat(jdbc.queryForList("""
                SELECT doctor_id FROM outpatient_room_doctor_events
                WHERE encounter_id = ? AND actor_user_id = ? ORDER BY occurred_at
                """, UUID.class, encounter, staff.id()))
                .containsExactly(original.id(), replacement.id());
        assertThat(jdbc.queryForObject("""
                SELECT author_doctor_id FROM clinical_notes WHERE encounter_id = ?
                """, UUID.class, encounter)).isEqualTo(original.id());
        assertThat(jdbc.queryForList("""
                SELECT to_status FROM encounter_status_histories
                WHERE encounter_id = ? ORDER BY occurred_at, id
                """, String.class, encounter))
                .containsExactly("scheduled", "arrived", "in_progress", "completed");
        assertThat(jdbc.queryForObject("""
                SELECT resolved_by_user_id FROM medical_encounters WHERE id = ?
                """, UUID.class, encounter)).isEqualTo(replacement.actor().id());
    }

    private void verifyPaymentAndLastRoom(UUID visit, UUID encounter, UUID actor) {
        assertThat(jdbc.queryForObject("""
                SELECT sum(amount_vnd) FROM outpatient_money_movements WHERE visit_id = ?
                """, Long.class, visit)).isEqualTo(150_000L);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM outpatient_money_movements WHERE visit_id = ?
                """, Integer.class, visit)).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM outpatient_finalizations WHERE visit_id = ?
                """, Integer.class, visit)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM outpatient_examination_payment_items WHERE visit_id = ?
                """, Integer.class, visit)).isEqualTo(3);
        assertThat(jdbc.queryForObject("""
                SELECT id FROM medical_encounters WHERE visit_id = ?
                ORDER BY resolution_revision DESC NULLS LAST LIMIT 1
                """, UUID.class, visit)).isEqualTo(encounter);
        assertThat(jdbc.queryForObject("""
                SELECT id FROM medical_encounters
                WHERE id = ? AND resolved_by_user_id = ? AND resolution_reason = 'Patient request'
                """, UUID.class, encounter, actor)).isEqualTo(encounter);
    }

    private Actor cashier() {
        Actor actor = actor(3);
        jdbc.update("""
                INSERT INTO outpatient_cashier_assignments(staff_user_id, assigned_by_user_id)
                VALUES (?, gen_random_uuid())
                """, actor.id());
        return actor;
    }

    private UUID room(Actor staff) {
        UUID room = UUID.randomUUID();
        jdbc.update("INSERT INTO outpatient_rooms(id, code, name) VALUES (?, ?, 'Synthetic room')",
                room, "TEST-" + room);
        grant(room, staff);
        return room;
    }

    private void grant(UUID room, Actor staff) {
        jdbc.update("""
                INSERT INTO outpatient_room_operator_assignments(
                    room_id, staff_user_id, assigned_by_user_id
                ) VALUES (?, ?, gen_random_uuid())
                """, room, staff.id());
    }

    private Doctor doctor() {
        Actor actor = actor(4);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO doctors(
                    id, external_user_id, license_authority, license_number, given_name
                )
                VALUES (?, ?, 'SYNTHETIC', ?, 'Synthetic physician')
                """, id, actor.id(), id.toString());
        given(accounts.getAccountWithValidRole(actor.id()))
                .willReturn(new UserServiceClient.AccountIdentity(actor.id(), true, 4));
        return new Doctor(id, actor);
    }

    private Actor actor(int role) {
        UUID id = UUID.randomUUID();
        String token = "room-test-" + id;
        given(decoder.decode(token)).willReturn(Jwt.withTokenValue(token)
                .header("alg", "RS256").subject(id.toString()).claim("role", role).build());
        return new Actor(id, "Bearer " + token);
    }

    private String issueAndCall(Actor registrar, String lane) throws Exception {
        String ticket = issue(registrar, lane);
        post(RECEPTION + "/calls", registrar, Map.of("requestId", UUID.randomUUID(), "queue", lane))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(ticket));
        return ticket;
    }

    private String issue(Actor registrar, String lane) throws Exception {
        return data(post(RECEPTION + "/tickets", registrar, Map.of(
                "requestId", UUID.randomUUID(), "queue", lane
        )).andExpect(status().isCreated())).get("id").asText();
    }

    private JsonNode call(UUID room, Actor staff) throws Exception {
        return data(post(ROOMS + room + "/calls", staff, Map.of("requestId", UUID.randomUUID()))
                .andExpect(status().isOk()));
    }

    private JsonNode roomFrom(JsonNode visit, UUID room) {
        return visit.get("rooms").valueStream()
                .filter(item -> room.equals(id(item.get("room"), "id")))
                .findFirst()
                .orElseThrow();
    }

    private Map<String, String> ticketChange(JsonNode ticket) {
        return Map.of("expectedChangedAt", ticket.get("changedAt").asText());
    }

    private UUID id(JsonNode value, String key) {
        return UUID.fromString(value.get(key).asText());
    }

    private JsonNode data(ResultActions response) throws Exception {
        byte[] body = response.andReturn().getResponse().getContentAsByteArray();
        return json.readTree(body).get("data");
    }

    private ResultActions get(String path, Actor actor) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get(path)
                .header("Authorization", actor.bearer()));
    }

    private ResultActions post(String path, Actor actor, Object body) throws Exception {
        return send(MockMvcRequestBuilders.post(path), actor, body);
    }

    private ResultActions send(MockHttpServletRequestBuilder request, Actor actor, Object body)
            throws Exception {
        request.header("Authorization", actor.bearer());
        if (body != null) {
            request.contentType("application/json").content(json.writeValueAsString(body));
        }

        return mvc.perform(request);
    }

    private List<Integer> race(Callable<Integer> first, Callable<Integer> second) throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        var start = new CyclicBarrier(2);

        try {
            var left = pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return first.call();
            });
            var right = pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return second.call();
            });

            return List.of(left.get(20, TimeUnit.SECONDS), right.get(20, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    private record Actor(UUID id, String bearer) {
    }

    private record Doctor(UUID id, Actor actor) {
    }
}
