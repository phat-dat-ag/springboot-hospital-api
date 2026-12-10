package com.hospitalmanagement.hospital.outpatient;

import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named = "CLINICAL_INTAKE_TESTS", matches = "true")
@SpringBootTest
@AutoConfigureMockMvc
class OutpatientIntakeIntegrationTest {
    private static final String HOSPITAL = "/api/v1/hospital";
    private static final String INTAKE = HOSPITAL + "/outpatient";
    private static final String TICKETS = INTAKE + "/reception/tickets";
    private static final String CALLS = INTAKE + "/reception/calls";
    private static final String VISITS = INTAKE + "/visits";
    private static final String RATES = INTAKE + "/examination-rates";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @MockitoBean
    private JwtDecoder decoder;

    @MockitoBean
    private Clock clinicClock;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String url = Objects.requireNonNull(System.getenv("CLINICAL_INTAKE_JDBC_URL"));

        if (!url.matches("jdbc:postgresql://[^/]+/clinical_intake_test(?:\\?.*)?")) {
            throw new IllegalArgumentException(
                    "Use the dedicated clinical_intake_test database"
            );
        }

        registry.add("spring.datasource.url", () -> url);
        registry.add(
                "spring.datasource.username",
                () -> System.getenv("CLINICAL_INTAKE_DB_USER")
        );
        registry.add(
                "spring.datasource.password",
                () -> System.getenv("CLINICAL_INTAKE_DB_PASSWORD")
        );
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void tracesReceptionWriteReplayConflictValidationAndReadWithoutRequestValues(
            CapturedOutput output
    ) throws Exception {
        clinicInstant("2035-06-01T08:00:00Z");
        String staff = bearer(3, UUID.randomUUID());
        UUID requestId = UUID.randomUUID();
        String payload = ticketRequest("BHYT", requestId);

        mvc.perform(post(TICKETS).header("Authorization", staff)
                        .header("X-Correlation-ID", "fixture-logging-write")
                        .contentType("application/json").content(payload))
                .andExpect(status().isCreated());
        mvc.perform(post(TICKETS).header("Authorization", staff)
                        .header("X-Correlation-ID", "fixture-logging-replay")
                        .contentType("application/json").content(payload))
                .andExpect(status().isOk());
        mvc.perform(post(TICKETS).header("Authorization", staff)
                        .header("X-Correlation-ID", "fixture-logging-conflict")
                        .contentType("application/json").content(ticketRequest("PRIORITY", requestId)))
                .andExpect(status().isConflict());
        mvc.perform(post(TICKETS).header("Authorization", staff)
                        .header("X-Correlation-ID", "fixture-logging-validation")
                        .header("Idempotency-Key", "synthetic-private-idempotency")
                        .contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(TICKETS).header("Authorization", staff)
                        .header("X-Correlation-ID", "fixture-logging-read").param("queue", "BHYT"))
                .andExpect(status().isOk());

        String mrn = "LOG-" + UUID.randomUUID();
        var patient = data(send(HOSPITAL + "/patients", staff, """
                {"medicalRecordNumber":"%s","givenName":"PrivateSyntheticGivenName"}
                """.formatted(mrn)).andExpect(status().isCreated()).andReturn());
        mvc.perform(get(HOSPITAL + "/patients").header("Authorization", staff)
                        .header("X-Correlation-ID", "fixture-logging-patient-read")
                        .param("medicalRecordNumber", mrn))
                .andExpect(status().isOk());

        String logs = output.getOut();
        assertThat(logs).doesNotContain(
                staff.substring(7), requestId.toString(), "synthetic-private-idempotency",
                mrn, "PrivateSyntheticGivenName", patient.path("id").asText()
        );

        assertThat(event(logs, "write", "hospital.transaction.completed").path("outcome").asText())
                .isEqualTo("committed");
        var completion = event(logs, "write", "http.request.completed");
        assertThat(completion.path("http.response.status_code").asInt()).isEqualTo(201);
        var start = event(logs, "write", "http.request.started");
        assertThat(completion.path("traceId").asText()).matches("[a-f0-9]{32}")
                .isEqualTo(start.path("traceId").asText());
        assertThat(event(logs, "replay", "hospital.workflow.decision").path("outcome").asText())
                .isEqualTo("replayed");
        assertThat(event(logs, "conflict", "hospital.transaction.completed").path("outcome").asText())
                .isEqualTo("rolled_back");
        assertThat(event(logs, "conflict", "http.request.completed").path("errorCode").asText())
                .isEqualTo("OUTPATIENT_REQUEST_CONFLICT");
        assertThat(event(logs, "validation", "http.request.validation_failed")
                .path("validation.violations").toString()).contains("queue:NotNull", "requestId:NotNull");
        var read = event(logs, "read", "hospital.database.operation");
        assertThat(read.path("operation").asText()).isEqualTo("ReceptionQueueStore.list");
        assertThat(read.path("resultCount").asInt()).isEqualTo(1);
    }

    private JsonNode event(String logs, String correlation, String event) {
        List<JsonNode> matching = logs.lines().filter(line -> line.startsWith("{"))
                .map(json::readTree)
                .filter(line -> line.path("correlationId").asText().equals("fixture-logging-" + correlation))
                .filter(line -> line.path("event").asText().equals(event))
                .toList();
        assertThat(matching).as("%s on %s", event, correlation).hasSize(1);
        var record = matching.get(0);
        assertThat(record.path("level").asText()).isEqualTo("INFO");
        if (record.has("durationMs")) {
            assertThat(record.path("durationMs").asLong()).isNotNegative();
        }
        return record;
    }

    @Test
    void issuesIndependentNumbersAndClaimsDistinctTicketsWithStableReplays() throws Exception {
        clinicInstant("2034-01-01T18:00:00Z");
        String staff = bearer(3, UUID.randomUUID());
        String otherStaff = bearer(3, UUID.randomUUID());

        assertThat(issue("NON_BHYT", staff).get("number").asLong()).isEqualTo(3000);
        assertThat(issue("PRIORITY", staff).get("number").asLong()).isEqualTo(2000);

        String first = ticketRequest("BHYT", UUID.randomUUID());
        String second = ticketRequest("BHYT", UUID.randomUUID());
        var results = race(
                () -> send(TICKETS, staff, first).andExpect(status().isCreated()).andReturn(),
                () -> send(TICKETS, otherStaff, second).andExpect(status().isCreated()).andReturn()
        );

        assertThat(
                results.stream()
                        .map(this::data)
                        .map(ticket -> ticket.get("number").asLong())
        ).containsExactlyInAnyOrder(1000L, 1001L);

        String firstCall = ticketRequest("BHYT", UUID.randomUUID());
        String secondCall = ticketRequest("BHYT", UUID.randomUUID());
        var claims = race(
                () -> send(CALLS, staff, firstCall).andExpect(status().isOk()).andReturn(),
                () -> send(CALLS, otherStaff, secondCall).andExpect(status().isOk()).andReturn()
        );

        assertThat(claims.stream()
                .map(this::data)
                .map(ticket -> ticket.get("id").asText())
        ).containsExactlyInAnyOrder(
                data(results.get(0)).get("id").asText(),
                data(results.get(1)).get("id").asText()
        );

        send(CALLS, staff, firstCall)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(data(claims.get(0)).get("id").asText()));
        send(TICKETS, staff, first)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("serving"));
        send(CALLS, staff, ticketRequest("BHYT", UUID.randomUUID()))
                .andExpect(status().isNoContent());

        mvc.perform(get(TICKETS).header("Authorization", staff).param("queue", "BHYT")
                        .param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].clinicDate").value("2034-01-02"))
                .andExpect(jsonPath("$.data.items[0].patientId").doesNotExist())
                .andExpect(jsonPath("$.data.nextCursor").value(1000));
        mvc.perform(get(TICKETS).header("Authorization", staff).param("queue", "BHYT")
                        .param("after", "1000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].number").value(1001));
    }

    @Test
    void rejectsRangeExhaustionAndReplaysLastTicket() throws Exception {
        clinicInstant("2037-01-01T08:00:00Z");

        String staff = bearer(3, UUID.randomUUID());
        String lane = "NON_BHYT";

        var seed = issue(lane, staff);

        jdbc.update("""
                UPDATE outpatient_queue_counters SET last_reception_display_number = 3998
                WHERE reception_queue = 'non_bhyt' AND clinic_date = CAST(? AS date)
                """, seed.get("clinicDate").asText()
        );

        String last = ticketRequest(lane, UUID.randomUUID());

        var results = race(
                () -> send(TICKETS, staff, last).andReturn(),
                () -> send(TICKETS, staff, last).andReturn()
        );

        assertThat(results.stream().map(result -> result.getResponse().getStatus()))
                .containsExactlyInAnyOrder(200, 201);

        for (var result : results) {
            assertThat(data(result).path("number").asInt()).isEqualTo(3999);
        }

        send(TICKETS, staff, ticketRequest(lane, UUID.randomUUID()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUTPATIENT_RECEPTION_CAPACITY"));
        send(TICKETS, staff, last).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.number").value(3999));
    }

    @Test
    void reviewsAndPaysMultiRoomVisitsAtomicallyAndKeepsOriginalRates() throws Exception {
        clinicInstant("2030-03-02T08:00:00Z");
        String registrar = bearer(3, UUID.randomUUID());
        UUID cashierId = UUID.randomUUID();
        String cashier = bearer(3, cashierId);
        UUID adminId = UUID.randomUUID();
        String admin = bearer(5, adminId);
        UUID patient = registerAndFindPatient(registrar);
        List<UUID> rooms = activeRooms(5);
        UUID ticket = callNew("PRIORITY", registrar);
        String registerPath = TICKETS + "/" + ticket + "/visit";
        String registration = registration(patient, "BHYT", rooms);

        verifyAccess(registrar, registerPath, registration);
        send(registerPath, registrar, registration)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUTPATIENT_RATE_MISSING"));
        schedule(admin, "BHYT", "2030-03-02", 50_000);
        schedule(admin, "SERVICE", "2030-03-02", 70_000);
        verifyInvalidRooms(registrar, registerPath, patient, rooms);

        var visit = registerConcurrently(registerPath, registrar, registration);
        UUID visitId = UUID.fromString(visit.get("id").asText());
        String path = VISITS + "/" + visitId;
        String paymentPath = path + "/examination-payment";

        assertThat(visit.get("intakeStatus").asText()).isEqualTo("awaiting_payment");
        assertThat(visit.get("quote").get("amountVnd").asLong()).isEqualTo(250_000);
        assertThat(visit.get("rooms").size()).isEqualTo(5);
        assertThat(count("outpatient_tickets", visitId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM medical_encounters
                WHERE visit_id = ? AND status = 'scheduled' AND doctor_id IS NULL
                """, Integer.class, visitId)
        ).isEqualTo(5);

        mvc.perform(get(HOSPITAL
                        + "/encounters/"
                        + visit.get("rooms").get(0)
                        .get("encounterId").asText()
                ).header("Authorization", registrar))
                .andExpect(status().isNotFound());

        send(registerPath, registrar, registration)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(visitId.toString()));
        send(registerPath, registrar, registration(patient, "SERVICE", rooms))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUTPATIENT_REQUEST_CONFLICT"));
        UUID duplicate = callNew("BHYT", registrar);
        send(TICKETS + "/" + duplicate + "/visit", registrar, registration)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ENCOUNTER_OPEN_VISIT"));
        UUID serviceVisit = serviceVisit(registrar, cashier, adminId, cashierId, rooms.get(0));
        String originalPayment = payment(visit);
        pay(paymentPath, registrar, "unauthorized", originalPayment)
                .andExpect(status().isForbidden());
        mvc.perform(get(path).header("Authorization", bearer(3, UUID.randomUUID())))
                .andExpect(status().isForbidden());

        schedule(admin, "BHYT", "2030-03-03", 60_000);
        clinicInstant("2030-03-02T17:00:00Z");
        pay(paymentPath, cashier, "first", originalPayment)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUTPATIENT_QUOTE_STALE"));
        var review = data(mvc.perform(get(path).header("Authorization", cashier))
                .andExpect(status().isOk()).andReturn());
        assertThat(review.get("quote").get("amountVnd").asLong()).isEqualTo(300_000);
        String confirmation = payment(review);

        verifyPaymentRollback(paymentPath, cashier, confirmation, visitId, rooms);
        JsonNode paid = confirmConcurrently(paymentPath, cashier, confirmation);
        verifyPaidVisit(visitId, paid);

        String successfulKey = jdbc.queryForObject(
                "SELECT request_key FROM outpatient_money_movements WHERE visit_id = ?",
                String.class, visitId
        );
        var replay = data(pay(paymentPath, cashier, successfulKey, confirmation)
                .andExpect(status().isOk()).andReturn());
        assertThat(replay.get("payment")).isEqualTo(paid.get("payment"));
        assertThat(replay.get("rooms")).isEqualTo(paid.get("rooms"));
        pay(paymentPath, cashier, successfulKey, originalPayment)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUTPATIENT_REQUEST_CONFLICT"));
        pay(paymentPath, cashier, "different", confirmation)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUTPATIENT_ALREADY_PAID"));

        schedule(admin, "BHYT", "2030-03-04", 65_000);
        schedule(admin, "SERVICE", "2030-03-04", 90_000);
        clinicInstant("2030-03-04T08:00:00Z");
        mvc.perform(get(path).header("Authorization", cashier))
                .andExpect(jsonPath("$.data.payment.amountVnd").value(300_000));
        mvc.perform(get(VISITS + "/" + serviceVisit).header("Authorization", cashier))
                .andExpect(jsonPath("$.data.payment.amountVnd").value(70_000));
        mvc.perform(get(TICKETS + "/" + ticket).header("Authorization", registrar))
                .andExpect(jsonPath("$.data.status").value("served"));
    }

    private UUID serviceVisit(
            String registrar,
            String cashier,
            UUID admin,
            UUID cashierId,
            UUID room
    ) throws Exception {
        UUID patient = registerAndFindPatient(registrar);
        UUID normal = callNew("BHYT", registrar);
        String body = registration(patient, "SERVICE", List.of(room));

        send(TICKETS + "/" + normal + "/visit", registrar, body)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUTPATIENT_QUEUE_CATEGORY"));
        mvc.perform(post(TICKETS + "/" + normal + "/category-correction")
                        .header("Authorization", registrar))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("cancelled"));

        UUID priority = callNew("PRIORITY", registrar);
        var visit = data(send(TICKETS + "/" + priority + "/visit", registrar, body)
                .andExpect(status().isCreated()).andReturn());
        assertThat(visit.get("quote").get("amountVnd").asLong()).isEqualTo(70_000);

        String path = VISITS + "/" + visit.get("id").asText() + "/examination-payment";
        pay(path, cashier, "service", payment(visit)).andExpect(status().isForbidden());
        jdbc.update("""
                INSERT INTO outpatient_cashier_assignments(staff_user_id, assigned_by_user_id)
                VALUES (?, ?)
                """, cashierId, admin);
        pay(path, cashier, "service", payment(visit)).andExpect(status().isCreated());
        return UUID.fromString(visit.get("id").asText());
    }

    private void verifyAccess(String staff, String registerPath, String body) throws Exception {
        mvc.perform(get(TICKETS).param("queue", "BHYT")).andExpect(status().isUnauthorized());

        for (int role : new int[]{1, 2, 4, 5}) {
            String unauthorized = bearer(role, UUID.randomUUID());
            send(registerPath, unauthorized, body).andExpect(status().isForbidden());
            mvc.perform(get(INTAKE + "/rooms").header("Authorization", unauthorized))
                    .andExpect(status().isForbidden());
        }

        send(registerPath, bearer(3, UUID.randomUUID()), body).andExpect(status().isForbidden());
        send(RATES, staff, """
                {"paymentCategory":"BHYT","effectiveFrom":"2030-03-02","unitPriceVnd":50000}
                """).andExpect(status().isForbidden());
    }

    private void verifyInvalidRooms(
            String staff,
            String path,
            UUID patient,
            List<UUID> rooms
    ) throws Exception {
        mvc.perform(get(INTAKE + "/rooms").header("Authorization", staff).param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.nextCursor").isNotEmpty());

        send(path, staff, registration(patient, "BHYT", List.of()))
                .andExpect(status().isBadRequest());
        send(path, staff, registration(patient, "BHYT", List.of(rooms.get(0), rooms.get(0))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("OUTPATIENT_DUPLICATE_ROOM"));
        send(path, staff, registration(patient, "BHYT", List.of(UUID.randomUUID())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUTPATIENT_ROOM_UNAVAILABLE"));

        UUID inactive = rooms.get(0);
        jdbc.update("UPDATE outpatient_rooms SET is_active = false WHERE id = ?", inactive);
        try {
            send(path, staff, registration(patient, "BHYT", List.of(inactive)))
                    .andExpect(status().isConflict());
        } finally {
            jdbc.update("UPDATE outpatient_rooms SET is_active = true WHERE id = ?", inactive);
        }
    }

    private void verifyPaymentRollback(
            String path,
            String cashier,
            String confirmation,
            UUID visitId,
            List<UUID> rooms
    ) throws Exception {
        UUID lastRoom = rooms.stream().max(Comparator.comparing(UUID::toString)).orElseThrow();

        jdbc.execute("""
                CREATE FUNCTION reject_intake_test_ticket() RETURNS trigger
                LANGUAGE plpgsql AS $$
                BEGIN
                    RAISE EXCEPTION 'Synthetic ticket persistence failure';
                END;
                $$
                """);
        jdbc.execute("""
                CREATE TRIGGER reject_intake_test_ticket BEFORE INSERT ON outpatient_tickets
                FOR EACH ROW WHEN (NEW.room_id = '%s'::uuid)
                EXECUTE FUNCTION reject_intake_test_ticket()
                """.formatted(lastRoom));

        try {
            pay(path, cashier, "first", confirmation).andExpect(status().is5xxServerError());

            assertThat(count("outpatient_money_movements", visitId)).isZero();
            assertThat(count("outpatient_examination_payment_items", visitId)).isZero();
            assertThat(count("outpatient_tickets", visitId)).isEqualTo(1);
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM medical_encounters
                    WHERE visit_id = ? AND examination_price_vnd = 50000
                    """, Integer.class, visitId)).isEqualTo(5);
        } finally {
            jdbc.execute("DROP TRIGGER reject_intake_test_ticket ON outpatient_tickets");
            jdbc.execute("DROP FUNCTION reject_intake_test_ticket()");
        }
    }

    private JsonNode registerConcurrently(String path, String staff, String body) throws Exception {
        var outcomes = race(
                () -> send(path, staff, body).andReturn(),
                () -> send(path, staff, body).andReturn()
        );

        assertThat(outcomes.stream().map(result -> result.getResponse().getStatus()))
                .containsExactlyInAnyOrder(201, 200);
        assertThat(data(outcomes.get(0))).isEqualTo(data(outcomes.get(1)));
        return data(outcomes.get(0));
    }

    private JsonNode confirmConcurrently(
            String path,
            String cashier,
            String body
    ) throws Exception {
        var outcomes = race(
                () -> pay(path, cashier, "first", body).andReturn(),
                () -> pay(path, cashier, "second", body).andReturn()
        );

        assertThat(outcomes.stream().map(result -> result.getResponse().getStatus()))
                .containsExactlyInAnyOrder(201, 409);
        return data(outcomes.stream()
                .filter(result -> result.getResponse().getStatus() == 201)
                .findFirst().orElseThrow());
    }

    private void verifyPaidVisit(UUID visit, JsonNode paid) {
        assertThat(paid.get("intakeStatus").asText()).isEqualTo("paid");
        assertThat(paid.get("payment").get("amountVnd").asLong()).isEqualTo(300_000);
        assertThat(count("outpatient_money_movements", visit)).isEqualTo(1);
        assertThat(count("outpatient_examination_payment_items", visit)).isEqualTo(5);
        assertThat(count("outpatient_tickets", visit)).isEqualTo(6);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM outpatient_tickets t
                JOIN outpatient_queue_counters c ON c.id = t.counter_id
                JOIN medical_encounters e ON e.id = t.encounter_id
                WHERE t.visit_id = ? AND c.room_id = e.room_id
                    AND t.ticket_number = 1 AND t.status = 'waiting'
                """, Integer.class, visit)).isEqualTo(5);
    }

    private int count(String table, UUID visit) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM " + table + " WHERE visit_id = ?", Integer.class, visit
        ));
    }

    private List<MvcResult> race(Callable<MvcResult> first, Callable<MvcResult> second)
            throws Exception {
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

    private List<UUID> activeRooms(int count) {
        List<UUID> rooms = new ArrayList<>();
        for (int index = 1; index <= count; index++) {
            UUID id = UUID.randomUUID();
            jdbc.update("INSERT INTO outpatient_rooms(id, code, name) VALUES (?, ?, ?)",
                    id, "PHASE1-" + id, "Synthetic room " + index);
            rooms.add(id);
        }

        return rooms;
    }

    private UUID registerAndFindPatient(String staff) throws Exception {
        String mrn = "P1-" + UUID.randomUUID();
        String body = """
                {"medicalRecordNumber":"%s","givenName":"Synthetic"}
                """.formatted(mrn);
        var registered = data(send(HOSPITAL + "/patients", staff, body)
                .andExpect(status().isCreated()).andReturn());
        UUID patient = UUID.fromString(registered.get("id").asText());

        mvc.perform(get(HOSPITAL + "/patients").header("Authorization", staff)
                        .param("medicalRecordNumber", mrn))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(patient.toString()));
        return patient;
    }

    private void schedule(String admin, String category, String date, long price) throws Exception {
        send(RATES, admin, """
                {"paymentCategory":"%s","effectiveFrom":"%s","unitPriceVnd":%d}
                """.formatted(category, date, price)).andExpect(status().isCreated());
    }

    private UUID callNew(String queue, String staff) throws Exception {
        JsonNode issued = issue(queue, staff);
        send(CALLS, staff, ticketRequest(queue, UUID.randomUUID()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(issued.get("id").asText()));
        return UUID.fromString(issued.get("id").asText());
    }

    private JsonNode issue(String queue, String staff) throws Exception {
        return data(send(TICKETS, staff, ticketRequest(queue, UUID.randomUUID()))
                .andExpect(status().isCreated()).andReturn());
    }

    private String ticketRequest(String queue, UUID id) {
        return json.writeValueAsString(new IntakeDtos.TicketCommand(
                id, IntakeDtos.ReceptionQueue.valueOf(queue)
        ));
    }

    private String registration(UUID patient, String category, List<UUID> rooms) {
        return json.writeValueAsString(new IntakeDtos.RegisterVisit(
                patient, IntakeDtos.PaymentCategory.valueOf(category), rooms
        ));
    }

    private String payment(JsonNode visit) {
        return """
                {"quoteToken":"%s","method":"CASH"}
                """.formatted(visit.get("quote").get("token").asText());
    }

    private ResultActions send(String path, String bearer, String body) throws Exception {
        return mvc.perform(post(path).header("Authorization", bearer)
                .contentType("application/json").content(body));
    }

    private ResultActions pay(
            String path,
            String bearer,
            String key,
            String body
    ) throws Exception {
        return mvc.perform(post(path).header("Authorization", bearer).header("Idempotency-Key", key)
                .contentType("application/json").content(body));
    }

    private JsonNode data(MvcResult response) {
        return json.readTree(response.getResponse().getContentAsByteArray()).get("data");
    }

    private String bearer(int role, UUID actor) {
        String token = "fixture-" + UUID.randomUUID();
        given(decoder.decode(token)).willReturn(Jwt.withTokenValue(token)
                .header("alg", "RS256")
                .subject(actor.toString())
                .claim("role", role)
                .build());

        return "Bearer " + token;
    }

    private void clinicInstant(String instant) {
        given(clinicClock.instant()).willReturn(Instant.parse(instant));
        given(clinicClock.getZone()).willReturn(ZoneId.of("Asia/Ho_Chi_Minh"));
    }
}
