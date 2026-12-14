package com.hospitalmanagement.hospital.outpatient;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named = "CLINICAL_SETTLEMENT_TESTS", matches = "true")
@SpringBootTest
@AutoConfigureMockMvc
class OutpatientSettlementIntegrationTest extends ManagedOutpatientApiFixture {
    private static final long EXAMINATION_VND = 44_000;
    private static final long PROPOSED_VND = 1_576_000;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String url = Objects.requireNonNull(System.getenv("CLINICAL_SETTLEMENT_JDBC_URL"));

        if (!url.matches("jdbc:postgresql://[^/]+/clinical_settlement_test(?:\\?.*)?")) {
            throw new IllegalArgumentException(
                    "Use the dedicated clinical_settlement_test database"
            );
        }

        registry.add("spring.datasource.url", () -> url);
        registry.add(
                "spring.datasource.username",
                () -> System.getenv("CLINICAL_SETTLEMENT_DB_USER")
        );
        registry.add(
                "spring.datasource.password",
                () -> System.getenv("CLINICAL_SETTLEMENT_DB_PASSWORD")
        );
    }

    @Override
    protected long examinationRateVnd() {
        return EXAMINATION_VND;
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void refundsAgreedDepositsAndOriginalSkippedAllocation(boolean skipSecondRoom) throws Exception {
        Actor registrar = actor(3);
        Actor cashier = cashier();
        Actor operator = actor(3);
        Actor worker = actor(3);
        Actor verifier = actor(3);

        Doctor doctor = doctor();

        UUID firstRoom = room(operator);
        UUID secondRoom = room(operator);

        List<UUID> rooms = skipSecondRoom
                ? List.of(firstRoom, secondRoom)
                : List.of(firstRoom);

        JsonNode paid = pay(registrar, cashier, issueAndCall(registrar, "BHYT"), rooms, "BHYT");

        UUID visit = id(paid, "id");
        UUID encounter = open(paid, firstRoom, operator, doctor);
        UUID service = tariff(worker, verifier, operator);
        UUID performed = order(encounter, service, doctor);
        UUID refused = order(encounter, service, doctor);

        approve(visit, cashier, refused, 0L, true, "Synthetic settlement agreement")
                .andExpect(status().isCreated());
        post(work(service, refused) + "/start", worker, null).andExpect(status().isOk());
        cancel(encounter, refused, doctor).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM outpatient_charges WHERE ancillary_order_id = ?
                """, Integer.class, refused)).isZero();
        get(visitPath(visit) + "/ancillary-finance", cashier)
                .andExpect(jsonPath("$.data.balance.committedNotPerformedVnd").value(0));

        approve(visit, cashier, performed, 1_700_000, false, "Synthetic agreed advance")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.orders[0].patientPayVnd").value(PROPOSED_VND))
                .andExpect(jsonPath("$.data.orders[0].coverageReference").value("SYNTHETIC-BASIS"));
        Map<String, Object> extra = deposit(visit, cashier, 1_000_000);
        post(visitPath(visit) + "/ancillary-deposits", cashier, extra)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.kind").value("ancillary_top_up"));
        post(visitPath(visit) + "/ancillary-deposits", cashier, extra)
                .andExpect(status().isOk());

        String work = work(service, performed);

        post(work + "/start", worker, null).andExpect(status().isOk());
        post(work + "/performance", worker, null).andExpect(status().isOk());

        cancel(encounter, performed, doctor).andExpect(status().isConflict());
        finish(encounter, doctor);

        if (skipSecondRoom) {
            skip(id(roomFrom(paid, secondRoom), "encounterId"), operator);
            reviseFutureExaminationTariff(visit, operator);
        }

        JsonNode blocked = data(get(visitPath(visit) + "/finalization-review", doctor.actor())
                .andExpect(jsonPath("$.data.blockers[*].action", hasItem("record_or_verify_result"))));
        post(visitPath(visit) + "/finalization", doctor.actor(), signature(blocked))
                .andExpect(status().isConflict());
        get(visitPath(visit) + "/settlement-review", cashier)
                .andExpect(jsonPath("$.data.status").value("awaiting_clinical_signature"))
                .andExpect(jsonPath("$.data.responsibleEncounterId").value(encounter.toString()))
                .andExpect(jsonPath("$.data.responsibleDoctorId").value(doctor.id().toString()));
        jdbc.update("UPDATE doctors SET license_expires_on = DATE '2000-01-01' WHERE id = ?",
                doctor.id());
        get(visitPath(visit) + "/settlement-review", cashier)
                .andExpect(jsonPath("$.data.blockers[*].code", hasItem("RESPONSIBLE_DOCTOR_UNAVAILABLE")));
        jdbc.update("UPDATE doctors SET license_expires_on = NULL WHERE id = ?", doctor.id());

        verify(work, worker, verifier);
        sign(visit, doctor);
        JsonNode review = settlementReview(visit, cashier);
        long refund = skipSecondRoom ? 1_168_000 : 1_124_000;
        assertThat(review.get("breakdown").get("ancillaryDepositsVnd").asLong()).isEqualTo(2_700_000);
        assertThat(review.get("breakdown").get("balanceVnd").asLong()).isEqualTo(-refund);
        Map<String, Object> command = confirmation(review);
        post(visitPath(visit) + "/settlement", cashier, command)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.movementKind").value("settlement_refund"))
                .andExpect(jsonPath("$.data.balanceVnd").value(-refund));
        assertThat(jdbc.queryForObject("""
                SELECT amount_vnd FROM outpatient_money_movements
                WHERE visit_id = ? AND kind = 'settlement_refund'
                """, Long.class, visit)).isEqualTo(refund);
    }

    @Test
    void refundsTheEntireExaminationPaymentWhenEveryRoomIsUnvisited() throws Exception {
        Actor registrar = actor(3);
        Actor cashier = cashier();
        Actor operator = actor(3);

        UUID room = room(operator);
        JsonNode paid = pay(registrar, cashier, issueAndCall(registrar, "BHYT"), List.of(room), "BHYT");
        UUID visit = id(paid, "id");
        UUID encounter = id(roomFrom(paid, room), "encounterId");
        String medicalRecordNumber = jdbc.queryForObject("""
                SELECT p.medical_record_number FROM patients p
                JOIN outpatient_visits v ON v.patient_id = p.id WHERE v.id = ?
                """, String.class, visit);
        var lookup = Map.of("medicalRecordNumber", medicalRecordNumber);
        String cashierLookup = INTAKE + "/cashier/visits/lookup";
        String settledLookup = cashierLookup + "?settled=true";

        post(cashierLookup, cashier, lookup)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].visitId").value(visit.toString()))
                .andExpect(jsonPath("$.data.items[0].settledAt").doesNotExist());
        post(settledLookup, cashier, lookup)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());

        skip(encounter, operator);

        var command = new HashMap<>(confirmation(settlementReview(visit, cashier)));
        command.put("administrativeReason", "Synthetic patient declined room care");
        post(visitPath(visit) + "/settlement", cashier, command)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.closureType").value("administrative"))
                .andExpect(jsonPath("$.data.balanceVnd").value(-EXAMINATION_VND))
                .andExpect(jsonPath("$.data.movementKind").value("settlement_refund"));

        post(cashierLookup, cashier, lookup)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());
        post(settledLookup, operator, lookup).andExpect(status().isForbidden());
        post(settledLookup, cashier, lookup)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].visitId").value(visit.toString()))
                .andExpect(jsonPath("$.data.items[0].settledAt").isString())
                .andExpect(jsonPath("$.data.items[0].actions.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].actions[0]")
                        .value("READ_RECORDED_SETTLEMENT"));
        get(visitPath(visit) + "/settlement-review", cashier)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("settled"))
                .andExpect(jsonPath("$.data.reviewToken").doesNotExist())
                .andExpect(jsonPath("$.data.settlement.balanceVnd").value(-EXAMINATION_VND));

        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM outpatient_finalizations WHERE visit_id = ?
                """, Integer.class, visit)).isZero();
    }

    @Test
    void allSkippedClosesWithoutSignatureAndRollsBackASettlementAuditFailure() throws Exception {
        Actor registrar = actor(3);
        Actor cashier = cashier();
        Actor operator = actor(3);
        UUID first = room(operator);
        UUID second = room(operator);
        JsonNode paid = pay(registrar, cashier, issueAndCall(registrar, "BHYT"),
                List.of(first, second), "BHYT");
        UUID visit = id(paid, "id");
        skip(id(roomFrom(paid, first), "encounterId"), operator);
        skip(id(roomFrom(paid, second), "encounterId"), operator);
        JsonNode review = settlementReview(visit, cashier);
        var command = new HashMap<>(confirmation(review));
        command.put("administrativeReason", "Synthetic patient declined all room care");
        assertThat(review.get("breakdown").get("examinationRefundVnd").asLong()).isEqualTo(88_000);
        get(visitPath(visit) + "/settlement-review", operator).andExpect(status().isForbidden());
        post(visitPath(visit) + "/settlement", operator, command).andExpect(status().isForbidden());

        post(visitPath(visit) + "/ancillary-deposits", cashier, deposit(visit, cashier, 10_000))
                .andExpect(status().isCreated());
        post(visitPath(visit) + "/settlement", cashier, command)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUTPATIENT_SETTLEMENT_STALE"));
        command.put("reviewToken", settlementReview(visit, cashier).get("reviewToken").asText());

        failSettlementAudit(visit);
        try {
            post(visitPath(visit) + "/settlement", cashier, command).andExpect(status().is5xxServerError());
            assertThat(closureRecords(visit)).isZero();
        } finally {
            jdbc.execute("DROP TRIGGER phase5_reject_settlement_audit ON clinical_audit_logs");
            jdbc.execute("DROP FUNCTION phase5_reject_settlement_audit()");
        }

        assertThat(race(
                () -> post(visitPath(visit) + "/settlement", cashier, command)
                        .andReturn().getResponse().getStatus(),
                () -> post(visitPath(visit) + "/settlement", cashier, command)
                        .andReturn().getResponse().getStatus()
        )).containsExactlyInAnyOrder(200, 201);
        assertThat(closureRecords(visit)).isEqualTo(3);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM outpatient_finalizations WHERE visit_id = ?
                """, Integer.class, visit)).isZero();
        get(visitPath(visit) + "/settlement-review", cashier)
                .andExpect(jsonPath("$.data.status").value("settled"))
                .andExpect(jsonPath("$.data.settlement.administrativeReason")
                        .value("Synthetic patient declined all room care"))
                .andExpect(jsonPath("$.data.breakdown.balanceVnd").value(-98_000));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void settlesAdditionalCollectionAndExactBalance(boolean fullDeposit) throws Exception {
        Actor registrar = actor(3);
        Actor cashier = cashier();
        Actor operator = actor(3);
        Actor worker = actor(3);
        Actor verifier = actor(3);
        Doctor doctor = doctor();
        UUID room = room(operator);
        JsonNode paid = pay(registrar, cashier, issueAndCall(registrar, "BHYT"), List.of(room), "BHYT");
        UUID visit = id(paid, "id");
        UUID encounter = open(paid, room, operator, doctor);
        UUID service = tariff(worker, verifier, operator);
        UUID order = order(encounter, service, doctor);

        approve(visit, cashier, order, fullDeposit ? PROPOSED_VND : 0,
                !fullDeposit, fullDeposit ? null : "Synthetic payment at final settlement")
                .andExpect(status().isCreated());
        String work = work(service, order);
        post(work + "/start", worker, null).andExpect(status().isOk());
        post(work + "/performance", worker, null).andExpect(status().isOk());
        verify(work, worker, verifier);
        finish(encounter, doctor);
        sign(visit, doctor);
        JsonNode review = settlementReview(visit, cashier);

        var settled = post(visitPath(visit) + "/settlement", cashier, confirmation(review))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.balanceVnd").value(fullDeposit ? 0 : PROPOSED_VND));
        if (fullDeposit) {
            settled.andExpect(jsonPath("$.data.movementId").doesNotExist());
        } else {
            settled.andExpect(jsonPath("$.data.movementKind").value("settlement_collection"));
        }
    }

    @Test
    void pausedDeparturePreservesStartedWorkAndLeavesAnUncollectedBalancePending() throws Exception {
        Actor registrar = actor(3);
        Actor cashier = cashier();
        Actor operator = actor(3);
        Actor worker = actor(3);
        Actor verifier = actor(3);
        Doctor doctor = doctor();
        UUID room = room(operator);
        JsonNode paid = pay(registrar, cashier, issueAndCall(registrar, "BHYT"), List.of(room), "BHYT");
        UUID visit = id(paid, "id");
        UUID encounter = open(paid, room, operator, doctor);
        UUID service = tariff(worker, verifier, operator);
        UUID started = order(encounter, service, doctor);
        UUID unstarted = order(encounter, service, doctor);
        String underway = work(service, started);
        String claimed = work(service, unstarted);

        approve(visit, cashier, started, 0, true, "Synthetic deferred payment")
                .andExpect(status().isCreated());
        approve(visit, cashier, unstarted, 500_000, true, "Synthetic advance")
                .andExpect(status().isCreated());
        post(underway + "/start", worker, null).andExpect(status().isOk());
        post(claimed + "/start", worker, null).andExpect(status().isOk());
        post(underway + "/work-start", verifier, null).andExpect(status().isForbidden());
        post(underway + "/work-start", worker, null)
                .andExpect(jsonPath("$.data.order.stage").value("work_started"));
        post(ROOM_CARE + encounter + "/pause", doctor.actor(), Map.of("orderIds", List.of(started)))
                .andExpect(status().isOk());

        var departure = departure();
        post(ROOM_CARE + encounter + "/departure", operator, departure)
                .andExpect(status().isForbidden());
        post(ROOM_CARE + encounter + "/departure", doctor().actor(), departure)
                .andExpect(status().isNotFound());
        JsonNode departed = data(post(ROOM_CARE + encounter + "/departure", doctor.actor(), departure)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("left_during_care"))
                .andExpect(jsonPath("$.data.ticket.status").value("cancelled")));
        assertThat(departed.get("startedAt").asText()).isNotBlank();
        assertThat(data(post(ROOM_CARE + encounter + "/departure", doctor.actor(), departure)
                .andExpect(status().isOk()))).isEqualTo(departed);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM encounter_status_histories
                WHERE encounter_id = ? AND to_status = 'left_during_care'
                """, Integer.class, encounter)).isEqualTo(1);

        JsonNode blocked = data(get(visitPath(visit) + "/finalization-review", doctor.actor())
                .andExpect(jsonPath("$.data.canFinalize").value(false))
                .andExpect(jsonPath("$.data.blockers[*].action", hasItem("complete_performance")))
                .andExpect(jsonPath("$.data.blockers[*].action", hasItem("record_refusal_and_cancel"))));
        post(visitPath(visit) + "/finalization", doctor.actor(), signature(blocked))
                .andExpect(status().isConflict());
        get(visitPath(visit) + "/settlement-review", cashier)
                .andExpect(jsonPath("$.data.status").value("awaiting_clinical_signature"))
                .andExpect(jsonPath("$.data.breakdown.examinationRefundVnd").value(0))
                .andExpect(jsonPath("$.data.reviewToken").doesNotExist());

        post(claimed + "/performance", worker, null).andExpect(status().isConflict());
        post(claimed + "/work-start", worker, null).andExpect(status().isConflict());
        cancel(encounter, unstarted, doctor).andExpect(status().isOk());
        cancel(encounter, started, doctor).andExpect(status().isConflict());
        get(visitPath(visit) + "/ancillary-finance", cashier)
                .andExpect(jsonPath("$.data.balance.committedNotPerformedVnd").value(PROPOSED_VND));
        assertThat(chargeCount(unstarted)).isZero();
        assertThat(chargeCount(started)).isZero();
        post(underway + "/performance", worker, null).andExpect(status().isOk());
        post(underway + "/performance", worker, null).andExpect(status().isOk());
        assertThat(chargeCount(started)).isEqualTo(1);

        get(visitPath(visit) + "/finalization-review", doctor.actor())
                .andExpect(jsonPath("$.data.blockers[*].action", hasItem("record_or_verify_result")));
        JsonNode draft = resultDraft(underway, worker);
        get(visitPath(visit) + "/finalization-review", doctor.actor())
                .andExpect(jsonPath("$.data.blockers[*].action", hasItem("verify_result")));
        post(underway + "/result-verification", verifier, Map.of("draftId", id(draft, "id")))
                .andExpect(status().isOk());
        get(visitPath(visit) + "/room-encounters/" + encounter + "/ancillary-orders/"
                + started + "/results", doctor.actor())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.current.values.text")
                        .value("Synthetic verified findings."));

        JsonNode review = data(get(visitPath(visit) + "/finalization-review", doctor.actor())
                .andExpect(jsonPath("$.data.canFinalize").value(true))
                .andExpect(jsonPath("$.data.clinicalOutcome").value("incomplete_care"))
                .andExpect(jsonPath("$.data.responsibleEncounterId").value(encounter.toString()))
                .andExpect(jsonPath("$.data.evidence.rooms[0].departureNote")
                        .value(departure.get("clinicalNote")))
                .andExpect(jsonPath("$.data.evidence.clinical[0].activeDiagnosisIds").isEmpty()));
        post(visitPath(visit) + "/finalization", doctor.actor(), signature(review))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.clinicalOutcome").value("incomplete_care"));

        JsonNode settlement = settlementReview(visit, cashier);
        long due = PROPOSED_VND - 500_000;
        assertThat(settlement.get("movementConfirmationRequired").asBoolean()).isTrue();
        assertThat(settlement.get("breakdown").get("balanceVnd").asLong()).isEqualTo(due);
        var command = new HashMap<>(confirmation(settlement));
        post(visitPath(visit) + "/settlement", cashier, command)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUTPATIENT_SETTLEMENT_MOVEMENT_REQUIRED"));
        assertThat(closureRecords(visit)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM outpatient_money_movements
                WHERE visit_id = ? AND kind IN ('settlement_collection', 'settlement_refund')
                """, Integer.class, visit)).isZero();

        command.put("movementConfirmed", true);
        post(visitPath(visit) + "/settlement", cashier, command)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.balanceVnd").value(due));
        post(visitPath(visit) + "/settlement", cashier, command).andExpect(status().isOk());
    }

    @Test
    void completedRoomTakesSignerPriorityAndOnlyUnvisitedRoomIsRefunded() throws Exception {
        Actor registrar = actor(3);
        Actor cashier = cashier();
        Actor operator = actor(3);
        Doctor firstDoctor = doctor();
        Doctor secondDoctor = doctor();
        UUID first = room(operator);
        UUID second = room(operator);
        UUID third = room(operator);
        JsonNode paid = pay(registrar, cashier, issueAndCall(registrar, "BHYT"),
                List.of(first, second, third), "BHYT");
        UUID visit = id(paid, "id");

        UUID completed = open(paid, first, operator, firstDoctor);
        finish(completed, firstDoctor);
        UUID departed = open(paid, second, operator, secondDoctor);
        post(ROOM_CARE + departed + "/skip", operator, Map.of("reason", "Synthetic refusal"))
                .andExpect(status().isConflict());
        post(ROOM_CARE + departed + "/departure", secondDoctor.actor(), departure())
                .andExpect(status().isOk());
        skip(id(roomFrom(paid, third), "encounterId"), operator);

        get(visitPath(visit) + "/finalization-review", secondDoctor.actor())
                .andExpect(jsonPath("$.data.responsibleDoctorId").value(firstDoctor.id().toString()))
                .andExpect(jsonPath("$.data.canFinalize").value(false))
                .andExpect(jsonPath("$.data.evidence.rooms[*].departureNote").isEmpty());
        sign(visit, firstDoctor);

        JsonNode review = settlementReview(visit, cashier);
        assertThat(review.get("breakdown").get("examinationRefundVnd").asLong())
                .isEqualTo(EXAMINATION_VND);
        assertThat(review.get("breakdown").get("balanceVnd").asLong()).isEqualTo(-EXAMINATION_VND);
        var command = new HashMap<>(confirmation(review));
        command.put("movementConfirmed", false);
        post(visitPath(visit) + "/settlement", cashier, command).andExpect(status().isConflict());
        assertThat(closureRecords(visit)).isZero();
        command.put("movementConfirmed", true);
        post(visitPath(visit) + "/settlement", cashier, command)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.movementKind").value("settlement_refund"));
    }

    @Test
    void latestDepartureIsResponsibleWhenNoRoomCompletes() throws Exception {
        Actor registrar = actor(3);
        Actor cashier = cashier();
        Actor operator = actor(3);
        Doctor firstDoctor = doctor();
        Doctor latestDoctor = doctor();
        UUID first = room(operator);
        UUID latest = room(operator);
        JsonNode paid = pay(registrar, cashier, issueAndCall(registrar, "BHYT"),
                List.of(first, latest), "BHYT");
        UUID visit = id(paid, "id");
        UUID firstEncounter = open(paid, first, operator, firstDoctor);
        post(ROOM_CARE + firstEncounter + "/departure", firstDoctor.actor(), departure())
                .andExpect(status().isOk());
        UUID latestEncounter = open(paid, latest, operator, latestDoctor);
        String prescriptions = ROOM_CARE + latestEncounter + "/prescriptions";
        JsonNode draft = data(post(prescriptions, latestDoctor.actor(), Map.of(
                "requestId", UUID.randomUUID(), "items", List.of()
        )).andExpect(status().isCreated()));
        post(ROOM_CARE + latestEncounter + "/departure", latestDoctor.actor(), departure())
                .andExpect(status().isOk());

        jdbc.update("UPDATE doctors SET license_expires_on = DATE '2000-01-01' WHERE id = ?",
                latestDoctor.id());
        get(visitPath(visit) + "/settlement-review", cashier)
                .andExpect(jsonPath("$.data.responsibleDoctorId").value(latestDoctor.id().toString()))
                .andExpect(jsonPath("$.data.responsibleEncounterId").value(latestEncounter.toString()))
                .andExpect(jsonPath("$.data.blockers[*].code", hasItem("RESPONSIBLE_DOCTOR_UNAVAILABLE")))
                .andExpect(jsonPath("$.data.blockers[*].action",
                        hasItem("restore_responsible_doctor_eligibility_or_wait_for_signer")))
                .andExpect(jsonPath("$.data.reviewToken").doesNotExist());
        jdbc.update("UPDATE doctors SET license_expires_on = NULL WHERE id = ?", latestDoctor.id());

        get(visitPath(visit) + "/finalization-review", latestDoctor.actor())
                .andExpect(jsonPath("$.data.blockers[*].code", hasItem("PRESCRIPTION_DRAFT_PENDING")));
        post(prescriptions + "/" + id(draft, "id") + "/discard", latestDoctor.actor(), Map.of(
                "expectedRevision", draft.get("revision").asInt(),
                "reason", "Synthetic draft abandoned after the patient left."
        )).andExpect(status().isOk());

        JsonNode review = data(get(visitPath(visit) + "/finalization-review", latestDoctor.actor())
                .andExpect(jsonPath("$.data.canFinalize").value(true)));
        var command = signature(review);
        post(visitPath(visit) + "/finalization", firstDoctor.actor(), command)
                .andExpect(status().isForbidden());
        post(visitPath(visit) + "/finalization", latestDoctor.actor(), command)
                .andExpect(status().isCreated());
        post(visitPath(visit) + "/finalization", latestDoctor.actor(), command)
                .andExpect(status().isOk());
        get(visitPath(visit) + "/finalization", latestDoctor.actor())
                .andExpect(jsonPath("$.data.clinicalOutcome").value("incomplete_care"));
    }

    @Test
    void competingCompletionAndDepartureResolveOnlyOnceAndKeepZeroBalanceClosure() throws Exception {
        Actor registrar = actor(3);
        Actor cashier = cashier();
        Actor operator = actor(3);
        Doctor doctor = doctor();
        UUID room = room(operator);
        UUID otherRoom = room(operator);
        JsonNode paid = pay(registrar, cashier, issueAndCall(registrar, "BHYT"),
                List.of(room, otherRoom), "BHYT");
        UUID visit = id(paid, "id");
        UUID encounter = open(paid, room, operator, doctor);
        writeChart(encounter, doctor.actor(), null);

        assertThat(race(
                () -> post(ROOM_CARE + encounter + "/completion", doctor.actor(), null)
                        .andReturn().getResponse().getStatus(),
                () -> post(ROOM_CARE + encounter + "/departure", doctor.actor(), departure())
                        .andReturn().getResponse().getStatus()
        )).containsExactlyInAnyOrder(200, 409);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM encounter_status_histories
                WHERE encounter_id = ? AND to_status IN ('completed', 'left_during_care')
                """, Integer.class, encounter)).isEqualTo(1);

        UUID other = open(paid, otherRoom, operator, doctor);
        post(ROOM_CARE + other + "/departure", doctor.actor(), departure())
                .andExpect(status().isOk());
        sign(visit, doctor);
        post(visitPath(visit) + "/settlement", cashier, confirmation(settlementReview(visit, cashier)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.balanceVnd").value(0))
                .andExpect(jsonPath("$.data.movementId").doesNotExist());
    }

    private static Map<String, Object> departure() {
        return Map.of("reason", "Patient left before the examination could be finished",
                "clinicalNote", "Initial assessment obtained. Further evaluation remains pending.");
    }

    private int chargeCount(UUID order) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM outpatient_charges WHERE ancillary_order_id = ?
                """, Integer.class, order);
    }

    private UUID open(JsonNode paid, UUID room, Actor operator, Doctor doctor) throws Exception {
        UUID encounter = id(roomFrom(paid, room), "encounterId");
        call(room, operator);
        assign(id(paid, "id"), encounter, operator, doctor);
        post(ROOM_CARE + encounter + "/arrival", operator, null).andExpect(status().isOk());
        post(ROOM_CARE + encounter + "/start", doctor.actor(), null).andExpect(status().isOk());

        return encounter;
    }

    private void finish(UUID encounter, Doctor doctor) throws Exception {
        writeChart(encounter, doctor.actor(), null);
        post(ROOM_CARE + encounter + "/completion", doctor.actor(), null).andExpect(status().isOk());
    }

    private void skip(UUID encounter, Actor operator) throws Exception {
        post(ROOM_CARE + encounter + "/skip", operator, Map.of("reason", "Synthetic patient choice"))
                .andExpect(status().isOk());
    }

    private UUID tariff(Actor worker, Actor verifier, Actor operator) {
        UUID service = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO ancillary_services(id, code, name, service_kind)
                VALUES (?, ?, 'Synthetic imaging', 'imaging')
                """, service, "SYNTHETIC-" + service);
        jdbc.update("""
                INSERT INTO ancillary_tariffs(service_id, effective_dates, price_vnd,
                    bhyt_coverage_basis_points, coverage_reference, recorded_by_user_id)
                VALUES (?, daterange('2000-01-01', '2200-01-01'), 1970000, 2000,
                    'SYNTHETIC-BASIS', ?)
                """, service, operator.id());
        jdbc.update("""
                INSERT INTO ancillary_staff_assignments(service_id, staff_user_id,
                    can_verify, assigned_by_user_id)
                VALUES (?, ?, false, ?), (?, ?, true, ?)
                """, service, worker.id(), operator.id(), service, verifier.id(), operator.id());

        return service;
    }

    private UUID order(UUID encounter, UUID service, Doctor doctor) throws Exception {
        var request = MockMvcRequestBuilders.post(ROOM_CARE + encounter + "/ancillary-orders")
                .header("Idempotency-Key", UUID.randomUUID());
        JsonNode result = data(send(request, doctor.actor(), Map.of("serviceId", service,
                "clinicalRequest", "Synthetic imaging order", "required", false))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.order.estimatedPatientPayVnd").value(PROPOSED_VND)));

        return id(result.get("order"), "id");
    }

    private ResultActions cancel(UUID encounter, UUID order, Doctor doctor) throws Exception {
        return post(ROOM_CARE + encounter + "/ancillary-orders/" + order + "/cancel",
                doctor.actor(), Map.of("reason", "Synthetic patient refusal"));
    }

    private ResultActions approve(
            UUID visit, Actor cashier, UUID order, long received, boolean deferred, String explanation
    ) throws Exception {
        var body = new HashMap<String, Object>();
        body.put("expectedRevision", revision(visit, cashier));
        body.put("orderIds", List.of(order));
        body.put("receivedVnd", received);
        body.put("deferToSettlement", deferred);
        if (explanation != null) {
            body.put("cashierExplanation", explanation);
        }

        return send(MockMvcRequestBuilders.post(visitPath(visit) + "/ancillary-authorizations")
                .header("Idempotency-Key", UUID.randomUUID()), cashier, body);
    }

    private Map<String, Object> deposit(UUID visit, Actor cashier, long amount) throws Exception {
        return Map.of("requestId", UUID.randomUUID(), "expectedRevision", revision(visit, cashier),
                "receivedVnd", amount, "reason", "Synthetic agreed additional deposit");
    }

    private long revision(UUID visit, Actor cashier) throws Exception {
        return data(get(visitPath(visit) + "/ancillary-finance", cashier)
                .andExpect(status().isOk())).get("revision").asLong();
    }

    private void verify(String work, Actor worker, Actor verifier) throws Exception {
        JsonNode draft = resultDraft(work, worker);
        post(work + "/result-verification", verifier, Map.of("draftId", id(draft, "id")))
                .andExpect(status().isOk());
    }

    private JsonNode resultDraft(String work, Actor worker) throws Exception {
        return data(send(put(work + "/result-draft"), worker, Map.of(
                "expectedRevision", 0, "text", "Synthetic verified findings."
        )).andExpect(status().isOk()));
    }

    private void sign(UUID visit, Doctor doctor) throws Exception {
        JsonNode review = data(get(visitPath(visit) + "/finalization-review", doctor.actor())
                .andExpect(jsonPath("$.data.canFinalize").value(true)));
        post(visitPath(visit) + "/finalization", doctor.actor(), signature(review))
                .andExpect(status().isCreated());
    }

    private JsonNode settlementReview(UUID visit, Actor cashier) throws Exception {
        return data(get(visitPath(visit) + "/settlement-review", cashier)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ready_for_settlement")));
    }

    private Map<String, Object> signature(JsonNode review) {
        return Map.of("requestId", UUID.randomUUID(), "reviewToken", review.get("reviewToken").asText(),
                "conclusion", "Synthetic overall conclusion.");
    }

    private Map<String, Object> confirmation(JsonNode review) {
        return Map.of("requestId", UUID.randomUUID(), "reviewToken", review.get("reviewToken").asText());
    }

    private void reviseFutureExaminationTariff(UUID visit, Actor actor) {
        jdbc.update("""
                UPDATE examination_rates rate SET effective_dates = daterange(
                    lower(rate.effective_dates), v.registration_date + 1)
                FROM outpatient_visits v
                WHERE v.id = ? AND rate.payment_category = v.payment_category
                    AND upper_inf(rate.effective_dates)
                """, visit);
        jdbc.update("""
                INSERT INTO examination_rates(payment_category, effective_dates, unit_price_vnd,
                    recorded_by_user_id)
                SELECT payment_category, daterange(registration_date + 1, registration_date + 2),
                    93000, ? FROM outpatient_visits WHERE id = ?
                ON CONFLICT DO NOTHING
                """, actor.id(), visit);
    }

    private void failSettlementAudit(UUID visit) {
        jdbc.execute("""
                CREATE FUNCTION phase5_reject_settlement_audit() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.entity_type = 'outpatient_settlements' AND NEW.entity_id = '%s' THEN
                        RAISE EXCEPTION 'Synthetic settlement audit failure';
                    END IF;
                    RETURN NEW;
                END;
                $$;
                """.formatted(visit));
        jdbc.execute("""
                CREATE TRIGGER phase5_reject_settlement_audit BEFORE INSERT ON clinical_audit_logs
                FOR EACH ROW EXECUTE FUNCTION phase5_reject_settlement_audit()
                """);
    }

    private Integer closureRecords(UUID visit) {
        return jdbc.queryForObject("""
                SELECT (SELECT count(*) FROM outpatient_administrative_closures WHERE visit_id = ?)
                     + (SELECT count(*) FROM outpatient_settlements WHERE visit_id = ?)
                     + (SELECT count(*) FROM outpatient_money_movements
                        WHERE visit_id = ? AND kind = 'settlement_refund')
                """, Integer.class, visit, visit, visit);
    }

    private String work(UUID service, UUID order) {
        return INTAKE + "/ancillary/services/" + service + "/orders/" + order;
    }

    private String visitPath(UUID visit) {
        return INTAKE + "/visits/" + visit;
    }
}
