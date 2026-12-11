package com.hospitalmanagement.hospital.outpatient;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named = "CLINICAL_ANCILLARY_TESTS", matches = "true")
@SpringBootTest
@AutoConfigureMockMvc
class AncillaryWorkflowIntegrationTest extends ManagedOutpatientApiFixture {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String url = Objects.requireNonNull(System.getenv("CLINICAL_ANCILLARY_JDBC_URL"));
        if (!url.matches("jdbc:postgresql://[^/]+/clinical_ancillary_test(?:\\?.*)?")) {
            throw new IllegalArgumentException("Use only the clinical_ancillary_test database");
        }

        registry.add("spring.datasource.url", () -> url);
        registry.add(
                "spring.datasource.username", () -> System.getenv("CLINICAL_ANCILLARY_DB_USER")
        );
        registry.add(
                "spring.datasource.password", () -> System.getenv("CLINICAL_ANCILLARY_DB_PASSWORD")
        );
    }

    @Test
    void authorizesAndPerformsAcrossRoomsWithoutDoubleAllocationOrCollection() throws Exception {
        Actor registrar = actor(3);
        Actor cashier = cashier();
        Actor operator = actor(3);
        Actor worker = actor(3);
        Actor verifier = actor(3);
        Actor outsider = actor(3);
        Doctor physicianA = doctor();
        Doctor physicianB = doctor();
        UUID blood = service("lab", 60_000, worker, verifier);
        UUID xray = service("imaging", 90_000, worker, verifier);
        UUID roomA = room(operator);
        UUID roomB = room(operator);

        String reception = issueAndCall(registrar, "NON_BHYT");
        JsonNode paid = pay(registrar, cashier, reception, List.of(roomA, roomB), "SERVICE");
        UUID visit = id(paid, "id");
        UUID roomAEncounter = openRoom(paid, roomA, operator, physicianA);
        UUID roomBEncounter = id(roomFrom(paid, roomB), "encounterId");

        get(INTAKE + "/ancillary/catalog", physicianA.actor()).andExpect(status().isOk());
        create(roomAEncounter, blood, true, "foreign", physicianB).andExpect(status().isNotFound());
        JsonNode ordered = data(create(roomAEncounter, blood, true, "first", physicianA)
                .andExpect(status().isCreated()));
        UUID first = id(ordered.get("order"), "id");
        create(roomAEncounter, blood, true, "first", physicianA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.order.id").value(first.toString()));
        create(roomAEncounter, xray, true, "first", physicianA)
                .andExpect(status().isConflict());

        UUID second = order(roomAEncounter, blood, false, physicianA);
        UUID third = order(roomAEncounter, blood, false, physicianA);
        String work = workPath(blood, first);
        post(work + "/start", worker, null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ANCILLARY_DEPOSIT_REQUIRED"));
        post(work + "/performance", worker, null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ANCILLARY_DEPOSIT_REQUIRED"));
        post(work + "/start", outsider, null).andExpect(status().isForbidden());
        post(workPath(xray, first) + "/start", worker, null).andExpect(status().isNotFound());

        get(INTAKE + "/ancillary/services/" + blood + "/worklist", worker)
                .andExpect(jsonPath("$.data.length()").value(3));
        get(financePath(visit), operator).andExpect(status().isForbidden());
        get(financePath(visit), cashier).andExpect(jsonPath("$.data.balance.examinationFeesVnd")
                .value(100_000));
        var firstDecision = new HashMap<>(decision(visit, cashier, first, 120_000));
        firstDecision.put("cashierExplanation", "Synthetic patient agreed to a larger deposit.");
        approve(visit, outsider, "deposit", firstDecision).andExpect(status().isForbidden());
        JsonNode funded = data(approve(visit, cashier, "deposit", firstDecision)
                .andExpect(status().isCreated()));
        assertThat(funded.get("decision").asText()).isEqualTo("funded");
        assertThat(id(funded, "paymentId")).isNotEqualTo(id(funded, "id"));
        approve(visit, cashier, "deposit", firstDecision)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(funded.get("id").asText()));
        var changed = new HashMap<String, Object>(firstDecision);
        changed.put("receivedVnd", 180_000);
        approve(visit, cashier, "deposit", changed).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUTPATIENT_REQUEST_CONFLICT"));

        writeChart(roomAEncounter, physicianA.actor(), null);
        post(ROOM_CARE + roomAEncounter + "/completion", physicianA.actor(), null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ANCILLARY_RESULTS_PENDING"))
                .andExpect(jsonPath("$.error.details[0].message").value(first.toString()));

        post(work + "/start", worker, null).andExpect(status().isOk());
        String worklist = INTAKE + "/ancillary/services/" + blood + "/worklist";
        get(worklist, worker)
                .andExpect(jsonPath("$.data[*].operator.assignedPerformer").value(hasItem(true)))
                .andExpect(jsonPath("$.data[*].operator.roomDeparted").value(hasItem(false)));
        get(worklist, verifier)
                .andExpect(jsonPath("$.data[*].operator.assignedPerformer")
                        .value(everyItem(is(false))));
        get(ROOM_CARE + roomAEncounter + "/ancillary-orders", physicianA.actor())
                .andExpect(jsonPath("$.data[*].operator").isEmpty());
        post(work + "/performance", worker, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.order.stage").value("awaiting_result"));
        post(work + "/performance", worker, null).andExpect(status().isOk());
        assertThat(charges(first)).isEqualTo(1);
        verifyLab(visit, roomAEncounter, first, blood, worker, verifier, physicianA, true);

        long revision = revision(visit, cashier);
        var outcomes = race(
                () -> approve(visit, cashier, "balance-a", decision(revision, second, 0))
                        .andReturn().getResponse().getStatus(),
                () -> approve(visit, cashier, "balance-b", decision(revision, third, 0))
                        .andReturn().getResponse().getStatus()
        );
        assertThat(outcomes).containsExactlyInAnyOrder(201, 409);
        UUID toTopUp = outcomes.get(0) == 201 ? third : second;
        UUID authorizedAgainstBalance = outcomes.get(0) == 201 ? second : third;
        approve(visit, cashier, "missing-top-up", decision(visit, cashier, toTopUp, 0))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ANCILLARY_DEPOSIT_AMOUNT"));
        var topUp = decision(visit, cashier, toTopUp, 60_000);
        assertApprovalRollback(visit, cashier, topUp);
        approve(visit, cashier, "top-up", topUp).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.decision").value("funded"));
        assertThat(movements(visit)).containsExactlyInAnyOrder(
                "examination_payment", "ancillary_deposit", "ancillary_top_up"
        );

        UUID authorizationWithoutMoney = jdbc.queryForObject("""
                SELECT a.id FROM ancillary_authorizations a
                JOIN ancillary_authorization_orders c ON c.authorization_id = a.id
                WHERE c.order_id = ? AND a.decision = 'existing_balance'
                    AND a.funding_movement_id IS NULL
                """, UUID.class, authorizedAgainstBalance);
        assertThat(authorizationWithoutMoney).isNotNull();
        cancel(roomAEncounter, authorizedAgainstBalance, physicianA);
        get(financePath(visit), cashier)
                .andExpect(jsonPath("$.data.balance.availableVnd").value(60_000));
        post(ROOM_CARE + roomAEncounter + "/completion", physicianA.actor(), null)
                .andExpect(status().isOk());

        assertThat(openRoom(paid, roomB, operator, physicianB)).isEqualTo(roomBEncounter);
        UUID image = order(roomBEncounter, xray, true, physicianB);
        create(roomBEncounter, xray, true, "wrong-room", physicianA)
                .andExpect(status().isNotFound());
        approve(visit, cashier, "xray-top-up", decision(visit, cashier, image, 30_000))
                .andExpect(status().isCreated());
        String imagingWork = workPath(xray, image);
        post(imagingWork + "/start", worker, null).andExpect(status().isOk());
        post(imagingWork + "/performance", worker, null).andExpect(status().isOk());
        UUID foreignAttachment = attachment(roomAEncounter, worker);
        draft(imagingWork, worker, Map.of(
                "expectedRevision", 0,
                "text", "Synthetic X-ray report.",
                "attachmentId", foreignAttachment
        )).andExpect(status().isNotFound());
        UUID imageAttachment = attachment(roomBEncounter, worker);
        JsonNode draft = data(draft(imagingWork, worker, Map.of(
                "expectedRevision", 0,
                "text", "Synthetic X-ray report.",
                "attachmentId", imageAttachment
        )).andExpect(status().isOk()));
        verify(imagingWork, verifier, draft).andExpect(status().isOk());
        get(doctorResult(visit, roomBEncounter, image), physicianB.actor())
                .andExpect(jsonPath("$.data.current.values.text").value("Synthetic X-ray report."))
                .andExpect(jsonPath("$.data.current.values.attachmentId")
                        .value(imageAttachment.toString()));
        get(doctorResult(visit, roomBEncounter, first), physicianB.actor())
                .andExpect(status().isNotFound());
        writeChart(roomBEncounter, physicianB.actor(), null);
        post(ROOM_CARE + roomBEncounter + "/completion", physicianB.actor(), null)
                .andExpect(status().isOk());

        assertThat(jdbc.queryForList("""
                SELECT ordering_doctor_id FROM ancillary_orders WHERE visit_id = ?
                AND id IN (?, ?) ORDER BY ordered_at
                """, UUID.class, visit, first, image))
                .containsExactly(physicianA.id(), physicianB.id());
        assertThat(jdbc.queryForObject("""
                SELECT status FROM ancillary_orders WHERE id = ?
                """, String.class, toTopUp)).isEqualTo("ordered");
        assertThat(charges(image)).isEqualTo(1);
    }

    @Test
    void verifiesResultsWhilePausedAndResumesTheSameRoomAfterAnotherRoomCompletes()
            throws Exception {
        Actor registrar = actor(3);
        Actor cashier = cashier();
        Actor operator = actor(3);
        Actor worker = actor(3);
        Actor verifier = actor(3);

        Doctor physicianA = doctor();
        Doctor physicianB = doctor();

        UUID blood = service("lab", 60_000, worker, verifier);
        UUID roomA = room(operator);
        UUID roomB = room(operator);

        JsonNode paid = pay(
                registrar,
                cashier,
                issueAndCall(registrar, "NON_BHYT"),
                List.of(roomA, roomB),
                "SERVICE"
        );

        UUID visit = id(paid, "id");
        UUID encounterA = openRoom(paid, roomA, operator, physicianA);

        String pathA = ROOM_CARE + encounterA;
        String progress = INTAKE + "/visits/" + visit + "/progress";

        UUID ticket = id(roomFrom(paid, roomA), "ticketId");

        String ticketPath = ROOMS + roomA + "/tickets/" + ticket;

        UUID awaited = order(encounterA, blood, true, physicianA);
        UUID secondAwaited = order(encounterA, blood, false, physicianA);
        UUID note = id(writeChart(encounterA, physicianA.actor(), null), "id");
        UUID prescription = UUID.randomUUID();

        post(pathA + "/prescriptions", physicianA.actor(), Map.of(
                "requestId", prescription, "items", List.of()
        )).andExpect(status().isCreated());

        String startedAt = jdbc.queryForObject(
                "SELECT started_at::text FROM medical_encounters WHERE id = ?",
                String.class, encounterA
        );
        String originalNumber = data(get(ticketPath, operator).andExpect(status().isOk()))
                .get("number").asText();

        recordStructuredChart(encounterA, physicianA.actor());

        var selected = Map.of("orderIds", List.of(awaited, secondAwaited));

        post(pathA + "/pause", operator, selected).andExpect(status().isForbidden());
        post(pathA + "/pause", physicianB.actor(), selected).andExpect(status().isNotFound());
        post(pathA + "/pause", physicianA.actor(), Map.of("orderIds", List.of(UUID.randomUUID())))
                .andExpect(status().isBadRequest());
        post(pathA + "/pause", physicianA.actor(), selected)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("paused"))
                .andExpect(jsonPath("$.data.ticket.status").value("paused"))
                .andExpect(jsonPath("$.data.awaitedResults.readyToResume").value(false));

        get(ROOMS + roomA + "/tickets/current", operator).andExpect(status().isNoContent());
        get(CHART + encounterA + "/notes/" + note, physicianA.actor())
                .andExpect(jsonPath("$.data.status").value("signed"));
        post(pathA + "/completion", physicianA.actor(), null).andExpect(status().isConflict());
        post(pathA + "/resume", physicianA.actor(), null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ANCILLARY_RESULTS_PENDING"));
        get(INTAKE + "/visits/" + visit + "/finalization-review", operator)
                .andExpect(jsonPath("$.data.blockers[*].code").value(hasItem("ROOM_UNRESOLVED")));

        UUID encounterB = openRoom(paid, roomB, operator, physicianB);

        approve(
                visit,
                cashier,
                "phase43-result",
                decision(visit, cashier, awaited, 60_000)
        ).andExpect(status().isCreated());

        String work = workPath(blood, awaited);

        post(work + "/start", worker, null).andExpect(status().isOk());
        post(work + "/performance", worker, null).andExpect(status().isOk());

        verifyLab(visit, encounterA, awaited, blood, worker, verifier, physicianA, false);

        get(progress, operator)
                .andExpect(jsonPath("$.data.rooms[?(@.status == 'paused')]"
                        + ".awaitedResults.pendingOrderIds[*]")
                        .value(hasItem(secondAwaited.toString())));
        post(pathA + "/resume", physicianA.actor(), null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUTPATIENT_ROOM_STATE"));

        writeChart(encounterB, physicianB.actor(), null);

        post(ROOM_CARE + encounterB + "/completion", physicianB.actor(), null)
                .andExpect(status().isOk());
        get(CHART + encounterB + "/conclusion", physicianB.actor())
                .andExpect(jsonPath("$.data.conclusion").value("Synthetic room conclusion."));
        get(INTAKE + "/visits/" + visit + "/finalization-review", operator)
                .andExpect(jsonPath("$.data.blockers[*].code").value(hasItem("ROOM_UNRESOLVED")));

        String secondWork = workPath(blood, secondAwaited);

        approve(visit, cashier, "phase43-second", decision(visit, cashier, secondAwaited, 60_000))
                .andExpect(status().isCreated());
        post(secondWork + "/start", worker, null).andExpect(status().isOk());
        post(secondWork + "/performance", worker, null).andExpect(status().isOk());

        verifyLab(visit, encounterA, secondAwaited, blood, worker, verifier, physicianA, false);

        get(progress, operator).andExpect(jsonPath("$.data.rooms[?(@.status == 'paused')]"
                + ".awaitedResults.readyToResume").value(hasItem(true)));
        post(pathA + "/resume", physicianB.actor(), null).andExpect(status().isNotFound());

        pay(registrar, cashier, issueAndCall(registrar, "NON_BHYT"), List.of(roomA), "SERVICE");

        String queue = ROOMS + roomA;

        var outcomes = race(
                () -> post(pathA + "/resume", physicianA.actor(), null)
                        .andReturn().getResponse().getStatus(),
                () -> post(queue + "/calls", operator, Map.of("requestId", UUID.randomUUID()))
                        .andReturn().getResponse().getStatus()
        );

        assertThat(outcomes).containsExactlyInAnyOrder(200, 409);

        if (outcomes.get(0) == 409) {
            JsonNode current = data(get(queue + "/tickets/current", operator)
                    .andExpect(status().isOk()));
            post(queue + "/tickets/" + id(current, "id") + "/miss",
                    operator, ticketChange(current)).andExpect(status().isOk());
            post(pathA + "/resume", physicianA.actor(), null).andExpect(status().isOk());
        }

        get(queue + "/tickets/current", operator)
                .andExpect(jsonPath("$.data.id").value(ticket.toString()))
                .andExpect(jsonPath("$.data.encounterId").value(encounterA.toString()))
                .andExpect(jsonPath("$.data.number").value(Integer.parseInt(originalNumber)));

        assertThat(jdbc.queryForObject("""
                SELECT started_at::text FROM medical_encounters WHERE id = ? AND doctor_id = ?
                """, String.class, encounterA, physicianA.id())).isEqualTo(startedAt);

        get(pathA + "/prescriptions/" + prescription, physicianA.actor())
                .andExpect(jsonPath("$.data.status").value("draft"));
        get(CHART + encounterA + "/notes/" + note, physicianA.actor())
                .andExpect(jsonPath("$.data.status").value("signed"))
                .andExpect(jsonPath("$.data.content").value("Reviewed note."));
        post(pathA + "/prescriptions/" + prescription + "/discard", physicianA.actor(),
                Map.of("expectedRevision", 0, "reason", "Synthetic draft discarded"))
                .andExpect(status().isOk());
        post(pathA + "/completion", physicianA.actor(), null).andExpect(status().isOk());

        assertThat(jdbc.queryForList("""
                SELECT to_status FROM encounter_status_histories WHERE encounter_id = ?
                ORDER BY occurred_at, id
                """, String.class, encounterA))
                .containsSubsequence("arrived", "in_progress", "paused", "in_progress", "completed");
        assertThat(jdbc.queryForList("""
                SELECT status FROM outpatient_ticket_events WHERE ticket_id = ?
                ORDER BY occurred_at, id
                """, String.class, ticket))
                .containsExactly("waiting", "serving", "paused", "serving", "served");

        String visitPath = INTAKE + "/visits/" + visit;

        JsonNode review = data(get(visitPath + "/finalization-review", physicianA.actor())
                .andExpect(status().isOk()));
        post(visitPath + "/finalization", physicianA.actor(), Map.of(
                "requestId", UUID.randomUUID(), "reviewToken", review.get("reviewToken").asText(),
                "conclusion", "Synthetic overall visit conclusion."
        )).andExpect(status().isCreated());
        get(CHART + encounterA + "/conclusion", physicianA.actor())
                .andExpect(jsonPath("$.data.conclusion").value("Synthetic patient-specific conclusion."))
                .andExpect(jsonPath("$.data.templateText").value("Synthetic template text."));
    }

    private void recordStructuredChart(UUID encounter, Actor doctor) throws Exception {
        String chart = CHART + encounter;
        UUID accompanying = UUID.randomUUID();
        String code = "T-" + UUID.randomUUID();

        jdbc.update("""
                INSERT INTO diagnosis_codes(id, coding_system, system_version, code, description)
                VALUES (?, 'SYNTHETIC', '1', ?, 'Accompanying synthetic diagnosis')
                """, accompanying, accompanying.toString());
        jdbc.update("""
                INSERT INTO clinical_conclusion_templates(code, template_text)
                VALUES (?, 'Synthetic template text.')
                """, code);

        post(chart + "/notes", doctor, Map.of(
                "type", "patient_report", "content", "Synthetic patient-reported symptom."
        )).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.type").value("patient_report"));
        post(chart + "/diagnoses", doctor, Map.of(
                "diagnosisCodeId", accompanying, "primary", false
        )).andExpect(status().isCreated());
        jdbc.update("UPDATE diagnosis_codes SET description = 'Updated' WHERE id = ?", accompanying);
        get(chart + "/diagnoses", doctor)
                .andExpect(jsonPath("$.data.items[0].primary").value(true))
                .andExpect(jsonPath("$.data.items[1].primary").value(false))
                .andExpect(jsonPath("$.data.items[1].code.description")
                        .value("Accompanying synthetic diagnosis"));
        get("/api/v1/hospital/conclusion-templates", doctor)
                .andExpect(jsonPath("$.data.items[*].code").value(hasItem(code)));
        send(put(chart + "/conclusion"), doctor, Map.of(
                "templateCode", code, "conclusion", "Synthetic patient-specific conclusion."
        )).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.templateCode").value(code));
        jdbc.update("UPDATE clinical_conclusion_templates SET template_text = 'Updated' WHERE code = ?",
                code);
    }

    @Test
    void acknowledgesCancelledWorkAndSerializesRecallAgainstResume() throws Exception {
        Actor registrar = actor(3);
        Actor cashier = cashier();
        Actor operator = actor(3);

        Doctor doctor = doctor();

        UUID room = room(operator);
        UUID ancillary = service("lab", 60_000, actor(3), actor(3));

        pay(registrar, cashier, issueAndCall(registrar, "NON_BHYT"), List.of(room), "SERVICE");
        JsonNode called = call(room, operator);
        String ticketPath = ROOMS + room + "/tickets/" + id(called, "id");
        JsonNode missed = data(post(ticketPath + "/miss", operator, ticketChange(called))
                .andExpect(status().isOk()));
        JsonNode paid = pay(registrar, cashier, issueAndCall(registrar, "NON_BHYT"),
                List.of(room), "SERVICE");
        UUID encounter = openRoom(paid, room, operator, doctor);
        String path = ROOM_CARE + encounter;
        UUID awaited = order(encounter, ancillary, true, doctor);
        post(path + "/pause", doctor.actor(), Map.of("orderIds", List.of(awaited)))
                .andExpect(status().isOk());
        cancel(encounter, awaited, doctor);
        post(path + "/resume", doctor.actor(), null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ANCILLARY_RESULTS_PENDING"));

        var acknowledgement = Map.of("acknowledgedCancelledOrderIds", List.of(awaited));
        var outcomes = race(
                () -> post(path + "/resume", doctor.actor(), acknowledgement)
                        .andReturn().getResponse().getStatus(),
                () -> post(ticketPath + "/recover", operator, ticketChange(missed))
                        .andReturn().getResponse().getStatus()
        );

        assertThat(outcomes).containsExactlyInAnyOrder(200, 409);

        String winner = outcomes.get(0) == 200
                ? encounter.toString()
                : called.get("encounterId").asText();
        get(ROOMS + room + "/tickets/current", operator)
                .andExpect(jsonPath("$.data.encounterId").value(winner));
    }

    @Test
    void distinguishesUnknownAndConfirmedZeroBhytAndPreservesWorkOnDeparture() throws Exception {
        Actor registrar = actor(3);
        Actor cashier = cashier();
        Actor operator = actor(3);
        Actor worker = actor(3);
        Actor verifier = actor(3);
        Doctor physician = doctor();
        UUID blood = service("lab", 60_000, worker, verifier);
        UUID room = room(operator);
        String reception = issueAndCall(registrar, "BHYT");
        JsonNode paid = pay(registrar, cashier, reception, List.of(room), "BHYT");
        UUID visit = id(paid, "id");
        UUID encounter = openRoom(paid, room, operator, physician);
        UUID order = order(encounter, blood, true, physician);

        var approval = decision(visit, cashier, order, 0);
        approve(visit, cashier, "unknown", approval)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ANCILLARY_PATIENT_PAY_UNKNOWN"));
        var zero = new HashMap<String, Object>(approval);
        zero.put("coverage", Map.of(order.toString(),
                Map.of("patientPayVnd", 0, "reference", "SYNTHETIC-CONFIRMATION")));
        approve(visit, cashier, "zero", zero)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.decision").value("no_patient_due"))
                .andExpect(jsonPath("$.data.paymentId").doesNotExist());
        assertThat(movements(visit)).containsExactly("examination_payment");

        String work = workPath(blood, order);
        post(work + "/start", worker, null).andExpect(status().isOk());
        post(work + "/performance", worker, null).andExpect(status().isOk());
        cancelRequest(encounter, order, physician).andExpect(status().isConflict());
        verifyLab(visit, encounter, order, blood, worker, verifier, physician, false);
        UUID pending = order(encounter, blood, false, physician);
        String skip = ROOM_CARE + encounter + "/skip";
        post(skip, operator, Map.of("reason", "Synthetic patient request"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUTPATIENT_ROOM_STATE"));
        post(ROOM_CARE + encounter + "/departure", physician.actor(), Map.of(
                "reason", "Synthetic patient request",
                "clinicalNote", "First result verified. Remaining evaluation incomplete."
        ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("left_during_care"));
        cancel(encounter, pending, physician);

        assertThat(charges(order)).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT patient_pay_vnd FROM outpatient_charges WHERE ancillary_order_id = ?
                """, Long.class, order)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT bhyt_covered_vnd FROM outpatient_charges WHERE ancillary_order_id = ?
                """, Long.class, order)).isEqualTo(60_000);
        assertThat(movements(visit)).containsExactly("examination_payment");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM outpatient_finalizations WHERE visit_id = ?
                """, Integer.class, visit)).isZero();
    }

    private void verifyLab(
            UUID visit,
            UUID encounter,
            UUID order,
            UUID service,
            Actor worker,
            Actor verifier,
            Doctor physician,
            boolean correct
    ) throws Exception {
        String work = workPath(service, order);
        JsonNode draft = data(draft(work, worker,
                Map.of("expectedRevision", 0, "numericValue", 13.4, "unit", "g/dL"))
                .andExpect(status().isOk()));
        get(doctorResult(visit, encounter, order), physician.actor())
                .andExpect(jsonPath("$.data.draft").doesNotExist())
                .andExpect(jsonPath("$.data.current").doesNotExist());
        verify(work, worker, draft).andExpect(status().isForbidden());
        verify(work, verifier, draft).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.revision").value(1));

        if (!correct) {
            return;
        }

        JsonNode revision = data(draft(work, worker, Map.of(
                "expectedRevision", 1,
                "numericValue", 13.5,
                "unit", "g/dL",
                "correctionReason", "Synthetic value checked"
        )).andExpect(status().isOk()));
        verify(work, verifier, draft).andExpect(status().isConflict());
        verify(work, verifier, revision).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.replacesRevision").value(1));
        get(doctorResult(visit, encounter, order), physician.actor())
                .andExpect(jsonPath("$.data.current.values.numericValue").value(13.5))
                .andExpect(jsonPath("$.data.history.length()").value(2))
                .andExpect(jsonPath("$.data.history[0].auditId").isNotEmpty())
                .andExpect(jsonPath("$.data.history[1].reportedBy").value(worker.id().toString()))
                .andExpect(jsonPath("$.data.history[1].verifiedBy")
                        .value(verifier.id().toString()));
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM ancillary_result_revisions r
                JOIN clinical_audit_logs a ON a.id = r.audit_id WHERE r.order_id = ?
                """, Integer.class, order)).isEqualTo(2);
    }

    private void assertApprovalRollback(UUID visit, Actor cashier, Map<String, Object> body)
            throws Exception {
        jdbc.execute("""
                CREATE FUNCTION phase3_reject_coverage() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    RAISE EXCEPTION 'Synthetic rollback check';
                END;
                $$;
                CREATE TRIGGER phase3_reject_coverage
                BEFORE INSERT ON ancillary_authorization_orders
                FOR EACH ROW EXECUTE FUNCTION phase3_reject_coverage()
                """);

        try {
            approve(visit, cashier, "top-up", body).andExpect(status().is5xxServerError());
            assertThat(movements(visit)).containsExactlyInAnyOrder(
                    "examination_payment", "ancillary_deposit"
            );
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM ancillary_authorizations
                    WHERE visit_id = ? AND request_key = 'top-up'
                    """, Integer.class, visit)).isZero();
        } finally {
            jdbc.execute("DROP TRIGGER phase3_reject_coverage ON ancillary_authorization_orders");
            jdbc.execute("DROP FUNCTION phase3_reject_coverage()");
        }
    }

    private UUID openRoom(JsonNode visit, UUID room, Actor staff, Doctor doctor) throws Exception {
        UUID encounter = id(roomFrom(visit, room), "encounterId");
        call(room, staff);
        assign(id(visit, "id"), encounter, staff, doctor);
        post(ROOM_CARE + encounter + "/arrival", staff, null).andExpect(status().isOk());
        post(ROOM_CARE + encounter + "/start", doctor.actor(), null).andExpect(status().isOk());
        return encounter;
    }

    private UUID service(String kind, long amount, Actor performer, Actor verifier) {
        UUID service = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO ancillary_services(id, code, name, service_kind, price_vnd)
                VALUES (?, ?, ?, ?, ?)
                """, service, service.toString(), "Synthetic " + kind, kind, amount);
        grantService(service, performer, false);
        grantService(service, verifier, true);
        return service;
    }

    private UUID attachment(UUID encounter, Actor actor) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO medical_attachments(
                    id, patient_id, encounter_id, uploaded_by_user_id, file_name,
                    media_type, storage_provider, storage_key, byte_size
                )
                SELECT ?, patient_id, id, ?, 'synthetic.txt',
                    'text/plain', 'synthetic', ?, 10
                FROM medical_encounters WHERE id = ?
                """, id, actor.id(), id.toString(), encounter);
        return id;
    }

    private void grantService(UUID service, Actor staff, boolean verifier) {
        jdbc.update("""
                INSERT INTO ancillary_staff_assignments(
                    service_id, staff_user_id, can_verify, assigned_by_user_id
                ) VALUES (?, ?, ?, gen_random_uuid())
                """, service, staff.id(), verifier);
    }

    private int charges(UUID order) {
        return Objects.requireNonNull(jdbc.queryForObject("""
                SELECT count(*) FROM outpatient_charges WHERE ancillary_order_id = ?
                """, Integer.class, order));
    }

    private List<String> movements(UUID visit) {
        return jdbc.queryForList(
                "SELECT kind FROM outpatient_money_movements WHERE visit_id = ?",
                String.class,
                visit
        );
    }

    private ResultActions create(
            UUID encounter, UUID service, boolean required, String key, Doctor doctor
    ) throws Exception {
        String path = ROOM_CARE + encounter + "/ancillary-orders";
        var request = MockMvcRequestBuilders.post(path).header("Idempotency-Key", key);
        return send(request, doctor.actor(), Map.of(
                "serviceId", service, "clinicalRequest", "Synthetic clinical request.",
                "required", required
        ));
    }

    private UUID order(UUID encounter, UUID service, boolean required, Doctor doctor)
            throws Exception {
        var response = create(encounter, service, required, UUID.randomUUID().toString(), doctor);
        return id(data(response.andExpect(status().isCreated())).get("order"), "id");
    }

    private void cancel(UUID encounter, UUID order, Doctor doctor) throws Exception {
        cancelRequest(encounter, order, doctor).andExpect(status().isOk());
    }

    private ResultActions cancelRequest(UUID encounter, UUID order, Doctor doctor)
            throws Exception {
        return post(ROOM_CARE + encounter + "/ancillary-orders/" + order + "/cancel",
                doctor.actor(), Map.of("reason", "Synthetic cancellation"));
    }

    private ResultActions draft(String work, Actor actor, Map<String, Object> body)
            throws Exception {
        return send(put(work + "/result-draft"), actor, body);
    }

    private ResultActions verify(String work, Actor actor, JsonNode draft) throws Exception {
        return post(work + "/result-verification", actor, Map.of("draftId", id(draft, "id")));
    }

    private ResultActions approve(UUID visit, Actor cashier, String key, Map<String, Object> body)
            throws Exception {
        var request = MockMvcRequestBuilders.post(INTAKE + "/visits/" + visit
                + "/ancillary-authorizations").header("Idempotency-Key", key);
        return send(request, cashier, body);
    }

    private long revision(UUID visit, Actor cashier) throws Exception {
        return data(get(financePath(visit), cashier).andExpect(status().isOk()))
                .get("revision").asLong();
    }

    private Map<String, Object> decision(UUID visit, Actor cashier, UUID order, long received)
            throws Exception {
        return decision(revision(visit, cashier), order, received);
    }

    private Map<String, Object> decision(long revision, UUID order, long received) {
        return Map.of("expectedRevision", revision, "orderIds", List.of(order),
                "receivedVnd", received);
    }

    private String financePath(UUID visit) {
        return INTAKE + "/visits/" + visit + "/ancillary-finance";
    }

    private String workPath(UUID service, UUID order) {
        return INTAKE + "/ancillary/services/" + service + "/orders/" + order;
    }

    private String doctorResult(UUID visit, UUID encounter, UUID order) {
        return INTAKE + "/visits/" + visit + "/room-encounters/" + encounter
                + "/ancillary-orders/" + order + "/results";
    }
}
