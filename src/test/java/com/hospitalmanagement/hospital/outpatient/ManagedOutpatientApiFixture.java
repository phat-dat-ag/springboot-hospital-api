package com.hospitalmanagement.hospital.outpatient;

import com.hospitalmanagement.hospital.integration.user.client.UserServiceClient;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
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
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

abstract class ManagedOutpatientApiFixture {
    private static final String HOSPITAL = "/api/v1/hospital";
    protected static final String INTAKE = HOSPITAL + "/outpatient";
    protected static final String RECEPTION = INTAKE + "/reception";
    protected static final String ROOMS = INTAKE + "/rooms/";
    protected static final String ROOM_CARE = INTAKE + "/room-encounters/";
    protected static final String CHART = HOSPITAL + "/encounters/";

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private Clock clinicClock;

    @MockitoBean
    private JwtDecoder decoder;

    @MockitoBean
    private UserServiceClient accounts;

    @BeforeEach
    void seedRates() {
        for (String category : List.of("bhyt", "service")) {
            jdbc.update("""
                    INSERT INTO examination_rates(
                        payment_category, effective_dates, unit_price_vnd, recorded_by_user_id
                    )
                    VALUES (?, daterange(?, NULL, '[)'), ?, gen_random_uuid())
                    ON CONFLICT DO NOTHING
                    """, category, LocalDate.now(clinicClock), examinationRateVnd());
        }
    }

    protected long examinationRateVnd() {
        return 50_000;
    }

    protected JsonNode pay(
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

    protected JsonNode writeChart(UUID encounter, Actor doctor, UUID foreignNote) throws Exception {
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

    protected void assign(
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

    protected Actor cashier() {
        Actor actor = actor(3);
        jdbc.update("""
                INSERT INTO outpatient_cashier_assignments(staff_user_id, assigned_by_user_id)
                VALUES (?, gen_random_uuid())
                """, actor.id());
        return actor;
    }

    protected UUID room(Actor staff) {
        UUID room = UUID.randomUUID();
        jdbc.update("INSERT INTO outpatient_rooms(id, code, name) VALUES (?, ?, 'Synthetic room')",
                room, "TEST-" + room);
        grant(room, staff);
        return room;
    }

    protected void grant(UUID room, Actor staff) {
        jdbc.update("""
                INSERT INTO outpatient_room_operator_assignments(
                    room_id, staff_user_id, assigned_by_user_id
                ) VALUES (?, ?, gen_random_uuid())
                """, room, staff.id());
    }

    protected Doctor doctor() {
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

    protected Actor actor(int role) {
        UUID id = UUID.randomUUID();
        String token = "room-test-" + id;
        given(decoder.decode(token)).willReturn(Jwt.withTokenValue(token)
                .header("alg", "RS256").subject(id.toString()).claim("role", role).build());
        return new Actor(id, "Bearer " + token);
    }

    protected String issueAndCall(Actor registrar, String lane) throws Exception {
        String ticket = issue(registrar, lane);
        post(RECEPTION + "/calls", registrar, Map.of("requestId", UUID.randomUUID(), "queue", lane))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(ticket));
        return ticket;
    }

    protected String issue(Actor registrar, String lane) throws Exception {
        return data(post(RECEPTION + "/tickets", registrar, Map.of(
                "requestId", UUID.randomUUID(), "queue", lane
        )).andExpect(status().isCreated())).get("id").asText();
    }

    protected JsonNode call(UUID room, Actor staff) throws Exception {
        return data(post(ROOMS + room + "/calls", staff, Map.of("requestId", UUID.randomUUID()))
                .andExpect(status().isOk()));
    }

    protected JsonNode roomFrom(JsonNode visit, UUID room) {
        return visit.get("rooms").valueStream()
                .filter(item -> room.equals(id(item.get("room"), "id")))
                .findFirst()
                .orElseThrow();
    }

    protected Map<String, String> ticketChange(JsonNode ticket) {
        return Map.of("expectedChangedAt", ticket.get("changedAt").asText());
    }

    protected UUID id(JsonNode value, String key) {
        return UUID.fromString(value.get(key).asText());
    }

    protected JsonNode data(ResultActions response) throws Exception {
        byte[] body = response.andReturn().getResponse().getContentAsByteArray();
        return json.readTree(body).get("data");
    }

    protected ResultActions get(String path, Actor actor) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get(path)
                .header("Authorization", actor.bearer()));
    }

    protected ResultActions post(String path, Actor actor, Object body) throws Exception {
        return send(MockMvcRequestBuilders.post(path), actor, body);
    }

    protected ResultActions send(MockHttpServletRequestBuilder request, Actor actor, Object body)
            throws Exception {
        request.header("Authorization", actor.bearer());
        if (body != null) {
            request.contentType("application/json").content(json.writeValueAsString(body));
        }

        return mvc.perform(request);
    }

    protected List<Integer> race(Callable<Integer> first, Callable<Integer> second) throws Exception {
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

    record Actor(
            UUID id,
            String bearer
    ) {
    }

    record Doctor(
            UUID id,
            Actor actor
    ) {
    }
}
