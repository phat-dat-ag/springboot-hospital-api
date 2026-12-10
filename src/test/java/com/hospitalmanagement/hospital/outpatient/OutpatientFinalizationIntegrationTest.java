package com.hospitalmanagement.hospital.outpatient;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named = "CLINICAL_FINALIZATION_TESTS", matches = "true")
@SpringBootTest
@AutoConfigureMockMvc
class OutpatientFinalizationIntegrationTest extends ManagedOutpatientApiFixture {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String url = Objects.requireNonNull(System.getenv("CLINICAL_FINALIZATION_JDBC_URL"));
        if (!url.matches("jdbc:postgresql://[^/]+/clinical_finalization_test(?:\\?.*)?")) {
            throw new IllegalArgumentException("Use the dedicated clinical_finalization_test database");
        }
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> System.getenv("CLINICAL_FINALIZATION_DB_USER"));
        registry.add("spring.datasource.password", () -> System.getenv("CLINICAL_FINALIZATION_DB_PASSWORD"));
    }

    @Test
    void signsSeparatePrescriptionsAndFinalizesFromTheLastRoomInReverseOrder() throws Exception {
        Actor registrar = actor(3);
        Actor operator = actor(3);
        Actor cashier = cashier();
        Doctor firstDoctor = doctor();
        Doctor secondDoctor = doctor();
        UUID firstRoom = room(operator);
        UUID secondRoom = room(operator);
        UUID medication = medication();

        JsonNode paid = pay(registrar, cashier, issueAndCall(registrar, "PRIORITY"),
                List.of(firstRoom, secondRoom), "SERVICE");
        UUID visit = id(paid, "id");
        UUID first = id(roomFrom(paid, firstRoom), "encounterId");
        assign(visit, first, operator, firstDoctor);
        UUID second = open(paid, secondRoom, operator, secondDoctor);

        get(INTAKE + "/medications?size=100", secondDoctor.actor())
                .andExpect(jsonPath("$.data[*].id", hasItem(medication.toString())));
        get(INTAKE + "/medications", registrar).andExpect(status().isForbidden());

        UUID draft = UUID.randomUUID();
        String secondRx = prescriptions(second) + "/" + draft;
        Map<String, ?> draftRequest = Map.of("requestId", draft, "items", List.of(item(medication, 3)));
        post(prescriptions(second), secondDoctor.actor(), draftRequest).andExpect(status().isCreated());
        post(prescriptions(second), secondDoctor.actor(), draftRequest).andExpect(status().isOk());
        send(put(secondRx), firstDoctor.actor(), Map.of(
                "expectedRevision", 0, "items", List.of(item(medication, 7))
        )).andExpect(status().isNotFound());
        send(put(secondRx), secondDoctor.actor(), Map.of(
                "expectedRevision", 0, "items", List.of(item(medication, 7))
        )).andExpect(status().isOk()).andExpect(jsonPath("$.data.revision").value(1));
        post(secondRx + "/signature", secondDoctor.actor(), Map.of("expectedRevision", 0))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PRESCRIPTION_CONFLICT"));
        post(ROOM_CARE + second + "/completion", secondDoctor.actor(), null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRESCRIPTION_DRAFT_PENDING"));
        post(secondRx + "/signature", secondDoctor.actor(), Map.of("expectedRevision", 1))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("signed"));
        send(put(secondRx), secondDoctor.actor(), Map.of(
                "expectedRevision", 1, "items", List.of(item(medication, 9))
        )).andExpect(status().isConflict());

        UUID replacement = UUID.randomUUID();
        post(secondRx + "/replacement", secondDoctor.actor(), Map.of(
                "requestId", replacement, "reason", "Synthetic instruction corrected",
                "items", List.of(item(medication, 8))
        )).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.supersedesId").value(draft.toString()));
        get(secondRx, secondDoctor.actor()).andExpect(jsonPath("$.data.items[0].quantity").value(7))
                .andExpect(jsonPath("$.data.status").value("superseded"));

        complete(second, secondDoctor);

        assertThat(id(review(visit, registrar), "responsibleEncounterId")).isEqualTo(second);
        open(paid, firstRoom, operator, firstDoctor);
        send(put(prescriptions(first) + "/" + draft), firstDoctor.actor(), Map.of(
                "expectedRevision", 1, "items", List.of(item(medication, 7))
        )).andExpect(status().isNotFound());

        UUID empty = UUID.randomUUID();
        String emptyPath = prescriptions(first) + "/" + empty;
        post(prescriptions(first), firstDoctor.actor(), Map.of("requestId", empty, "items", List.of()))
                .andExpect(status().isCreated());
        post(emptyPath + "/signature", firstDoctor.actor(), Map.of("expectedRevision", 0))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PRESCRIPTION_EMPTY"));
        assign(visit, first, operator, secondDoctor);
        get(emptyPath, firstDoctor.actor()).andExpect(status().isNotFound());
        get(emptyPath, secondDoctor.actor()).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.revision").value(0));
        post(emptyPath + "/signature", secondDoctor.actor(), Map.of("expectedRevision", 0))
                .andExpect(status().isNotFound());
        post(emptyPath + "/discard", secondDoctor.actor(), Map.of(
                "expectedRevision", 0, "reason", "Synthetic draft discarded"
        )).andExpect(status().isOk());

        assign(visit, first, operator, firstDoctor);
        UUID firstPrescription = UUID.randomUUID();
        post(prescriptions(first), firstDoctor.actor(), Map.of(
                "requestId", firstPrescription, "items", List.of(item(medication, 2))
        )).andExpect(status().isCreated());
        jdbc.update("UPDATE medications SET generic_name = 'Renamed synthetic catalog label' WHERE id = ?",
                medication);
        writeChart(first, firstDoctor.actor(), null);

        String firstSignature = prescriptions(first) + "/" + firstPrescription + "/signature";
        String firstCompletion = ROOM_CARE + first + "/completion";
        List<Integer> closingRace = race(
                () -> post(firstSignature, firstDoctor.actor(), Map.of("expectedRevision", 0))
                        .andReturn().getResponse().getStatus(),
                () -> post(firstCompletion, firstDoctor.actor(), null).andReturn().getResponse().getStatus()
        );
        assertThat(closingRace.get(0)).isEqualTo(200);
        assertThat(closingRace.get(1)).isIn(200, 409);
        if (closingRace.get(1) == 409) {
            post(firstCompletion, firstDoctor.actor(), null).andExpect(status().isOk());
        }

        JsonNode review = review(visit, firstDoctor.actor());
        assertThat(review.get("canFinalize").asBoolean()).isTrue();
        assertThat(review.get("evidence").get("clinical").size()).isEqualTo(2);
        var prescribed = review.get("evidence").get("clinical").valueStream()
                .flatMap(room -> room.get("prescriptions").valueStream()).toList();
        assertThat(prescribed).hasSize(2).allSatisfy(prescription -> {
            assertThat(prescription.get("signedAt").asString()).isNotBlank();
            assertThat(prescription.get("items").get(0).get("medication").get("genericName").asString())
                    .isEqualTo("Synthetic test medication");
        });
        assertThat(prescribed.stream().map(item -> id(item, "prescriberId")).toList())
                .containsExactlyInAnyOrder(firstDoctor.id(), secondDoctor.id());
        assertThat(prescribed.stream().map(item -> item.get("items").get(0).get("quantity").asInt()).toList())
                .containsExactlyInAnyOrder(2, 8);
        get(visitPath(visit) + "/finalization-review", secondDoctor.actor())
                .andExpect(jsonPath("$.data.evidence.clinical.length()").value(0));

        Map<String, ?> decision = decision(review);
        post(visitPath(visit) + "/finalization", secondDoctor.actor(), decision)
                .andExpect(status().isForbidden());
        List<Integer> outcomes = race(
                () -> post(visitPath(visit) + "/finalization", firstDoctor.actor(), decision)
                        .andReturn().getResponse().getStatus(),
                () -> post(visitPath(visit) + "/finalization", firstDoctor.actor(), decision)
                        .andReturn().getResponse().getStatus()
        );
        assertThat(outcomes).containsExactlyInAnyOrder(200, 201);
        post(visitPath(visit) + "/finalization", firstDoctor.actor(), decision(review))
                .andExpect(status().isConflict());
        get(visitPath(visit) + "/finalization", firstDoctor.actor())
                .andExpect(jsonPath("$.data.responsibleEncounterId").value(first.toString()))
                .andExpect(jsonPath("$.data.conclusion").value("Synthetic overall conclusion."))
                .andExpect(jsonPath("$.data.evidence.clinical.length()").value(2));
        get(visitPath(visit) + "/finalization", secondDoctor.actor()).andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM outpatient_finalizations WHERE visit_id = ?", Integer.class, visit
        )).isEqualTo(1);

        jdbc.update("UPDATE doctors SET license_expires_on = DATE '2000-01-01' WHERE id = ?",
                firstDoctor.id());
        get(prescriptions(first) + "/" + firstPrescription, firstDoctor.actor())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ENCOUNTER_DOCTOR_UNAVAILABLE"));
        assertMovements(visit, "examination_payment");
    }

    @Test
    void preservesLastSkipAndKeepsTheLatestCompletedRoomPhysicianResponsible() throws Exception {
        Actor registrar = actor(3);
        Actor operator = actor(3);
        Doctor examined = doctor();
        Doctor closing = doctor();
        UUID firstRoom = room(operator);
        UUID lastRoom = room(operator);

        JsonNode paid = pay(registrar, cashier(), issueAndCall(registrar, "PRIORITY"),
                List.of(firstRoom, lastRoom), "SERVICE");
        UUID visit = id(paid, "id");
        UUID first = open(paid, firstRoom, operator, examined);
        complete(first, examined);
        UUID last = id(roomFrom(paid, lastRoom), "encounterId");
        get(visitPath(visit) + "/finalization-review", operator)
                .andExpect(jsonPath("$.data.blockers[*].code", hasItem("ROOM_UNRESOLVED")));

        assign(visit, last, operator, closing);
        Map<String, ?> beforeSkip = decision(review(visit, examined.actor()));
        assertThat(race(
                () -> post(visitPath(visit) + "/finalization", examined.actor(), beforeSkip)
                        .andReturn().getResponse().getStatus(),
                () -> post(ROOM_CARE + last + "/skip", operator,
                        Map.of("reason", "Synthetic patient requested skip"))
                        .andReturn().getResponse().getStatus()
        )).containsExactly(409, 200);

        JsonNode review = review(visit, examined.actor());
        assertThat(id(review, "responsibleEncounterId")).isEqualTo(first);
        Map<String, ?> decision = decision(review);
        post(visitPath(visit) + "/finalization", operator, decision).andExpect(status().isForbidden());
        post(visitPath(visit) + "/finalization", closing.actor(), decision).andExpect(status().isForbidden());
        post(visitPath(visit) + "/finalization", examined.actor(), decision).andExpect(status().isCreated());

        JsonNode history = data(get(visitPath(visit) + "/finalization", examined.actor())
                .andExpect(status().isOk()));
        JsonNode skipped = history.get("evidence").get("rooms").valueStream()
                .filter(room -> last.equals(id(room, "encounterId"))).findFirst().orElseThrow();
        assertThat(skipped.get("skipReason").asString()).isEqualTo("Synthetic patient requested skip");
        assertThat(id(skipped, "resolvedBy")).isEqualTo(operator.id());
        assertThat(id(history, "signedBy")).isEqualTo(examined.actor().id());
        assertMovements(visit, "examination_payment");
    }

    @Test
    void singleRoomBlocksRequiredWorkAndRejectsReviewStaleAfterAResultCorrection() throws Exception {
        Actor registrar = actor(3);
        Actor operator = actor(3);
        Actor cashier = cashier();
        Actor performer = actor(3);
        Actor verifier = actor(3);
        Doctor doctor = doctor();
        UUID room = room(operator);

        JsonNode paid = pay(registrar, cashier, issueAndCall(registrar, "PRIORITY"),
                List.of(room), "SERVICE");
        UUID visit = id(paid, "id");
        UUID encounter = open(paid, room, operator, doctor);

        UUID service = ancillaryService(performer, verifier);
        String orderPath = ROOM_CARE + encounter + "/ancillary-orders";
        var orderCommand = MockMvcRequestBuilders.post(orderPath)
                .header("Idempotency-Key", UUID.randomUUID());
        JsonNode ordered = data(send(orderCommand,
                doctor.actor(), Map.of("serviceId", service, "required", true,
                        "clinicalRequest", "Synthetic imaging request"))
                .andExpect(status().isCreated()));
        UUID order = id(ordered.get("order"), "id");

        JsonNode pending = review(visit, doctor.actor());
        assertThat(pending.get("canFinalize").asBoolean()).isFalse();
        post(visitPath(visit) + "/finalization", doctor.actor(), decision(pending))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.details[*].code", hasItem("ANCILLARY_RESULTS_PENDING")));

        long revision = data(get(visitPath(visit) + "/ancillary-finance", cashier)
                .andExpect(status().isOk())).get("revision").asLong();
        send(MockMvcRequestBuilders.post(visitPath(visit) + "/ancillary-authorizations")
                        .header("Idempotency-Key", UUID.randomUUID()), cashier,
                Map.of("expectedRevision", revision, "orderIds", List.of(order), "receivedVnd", 12000))
                .andExpect(status().isCreated());

        String work = INTAKE + "/ancillary/services/" + service + "/orders/" + order;
        post(work + "/start", performer, null).andExpect(status().isOk());
        post(work + "/performance", performer, null).andExpect(status().isOk());
        report(work, performer, verifier, Map.of("expectedRevision", 0, "text", "Synthetic report."));
        complete(encounter, doctor);

        JsonNode previous = review(visit, doctor.actor());
        Map<String, ?> initialDecision = decision(previous);
        JsonNode correction = data(send(put(work + "/result-draft"), performer,
                Map.of("expectedRevision", 1, "text", "Synthetic corrected report.",
                        "correctionReason", "Synthetic review")).andExpect(status().isOk()));
        assertThat(race(
                () -> post(visitPath(visit) + "/finalization", doctor.actor(), initialDecision)
                        .andReturn().getResponse().getStatus(),
                () -> post(work + "/result-verification", verifier,
                        Map.of("draftId", id(correction, "id"))).andReturn().getResponse().getStatus()
        )).containsExactly(409, 200);
        post(visitPath(visit) + "/finalization", doctor.actor(), initialDecision)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUTPATIENT_REVIEW_STALE"));
        post(visitPath(visit) + "/finalization", doctor.actor(), decision(review(visit, doctor.actor())))
                .andExpect(status().isCreated());
        get(visitPath(visit) + "/finalization", doctor.actor())
                .andExpect(jsonPath("$.data.evidence.clinical[0].verifiedResults[0].revision").value(2))
                .andExpect(jsonPath("$.data.evidence.clinical[0].prescriptions.length()").value(0));
        send(put(work + "/result-draft"), performer, Map.of(
                "expectedRevision", 2, "text", "Further change", "correctionReason", "Synthetic"
        )).andExpect(status().isConflict());
        assertMovements(visit, "examination_payment", "ancillary_deposit");
    }

    @Test
    void allSkippedWithoutAssignmentCannotProduceAClinicalConclusion() throws Exception {
        Actor registrar = actor(3);
        Actor operator = actor(3);
        UUID room = room(operator);

        JsonNode paid = pay(registrar, cashier(), issueAndCall(registrar, "PRIORITY"),
                List.of(room), "SERVICE");
        UUID visit = id(paid, "id");
        UUID encounter = id(roomFrom(paid, room), "encounterId");
        post(ROOM_CARE + encounter + "/skip", operator, Map.of("reason", "Synthetic skip"))
                .andExpect(status().isOk());

        get(visitPath(visit) + "/finalization-review", registrar)
                .andExpect(jsonPath("$.data.blockers[*].code", hasItem("NO_COMPLETED_ROOM")))
                .andExpect(jsonPath("$.data.blockers[*].code", hasItem("RESPONSIBLE_ROOM_UNDETERMINED")))
                .andExpect(jsonPath("$.data.reviewToken").doesNotExist());
        assertMovements(visit, "examination_payment");
    }

    private UUID open(JsonNode paid, UUID room, Actor operator, Doctor doctor) throws Exception {
        UUID encounter = id(roomFrom(paid, room), "encounterId");
        call(room, operator);
        assign(id(paid, "id"), encounter, operator, doctor);
        post(ROOM_CARE + encounter + "/arrival", operator, null).andExpect(status().isOk());
        post(ROOM_CARE + encounter + "/start", doctor.actor(), null).andExpect(status().isOk());
        return encounter;
    }

    private void complete(UUID encounter, Doctor doctor) throws Exception {
        writeChart(encounter, doctor.actor(), null);
        post(ROOM_CARE + encounter + "/completion", doctor.actor(), null).andExpect(status().isOk());
    }

    private UUID medication() {
        UUID category = UUID.randomUUID();
        UUID medication = UUID.randomUUID();
        jdbc.update("INSERT INTO medication_categories (id, code, name) VALUES (?, ?, 'Synthetic')",
                category, category.toString());
        jdbc.update("""
                INSERT INTO medications (id, category_id, code, generic_name, dosage_form, strength)
                VALUES (?, ?, ?, 'Synthetic test medication', 'Synthetic form', 'Synthetic strength')
                """, medication, category, medication.toString());
        return medication;
    }

    private UUID ancillaryService(Actor performer, Actor verifier) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO ancillary_services (id, code, name, service_kind, price_vnd)
                VALUES (?, ?, 'Synthetic imaging', 'imaging', 12000)
                """, id, id.toString());
        jdbc.update("""
                INSERT INTO ancillary_staff_assignments (
                    service_id, staff_user_id, can_verify, assigned_by_user_id
                ) VALUES (?, ?, false, gen_random_uuid()), (?, ?, true, gen_random_uuid())
                """, id, performer.id(), id, verifier.id());
        return id;
    }

    private void report(String work, Actor performer, Actor verifier, Map<String, ?> body)
            throws Exception {
        JsonNode draft = data(send(put(work + "/result-draft"), performer, body)
                .andExpect(status().isOk()));
        post(work + "/result-verification", verifier, Map.of("draftId", id(draft, "id")))
                .andExpect(status().isOk());
    }

    private JsonNode review(UUID visit, Actor actor) throws Exception {
        return data(get(visitPath(visit) + "/finalization-review", actor).andExpect(status().isOk()));
    }

    private void assertMovements(UUID visit, String... expected) {
        assertThat(jdbc.queryForList(
                "SELECT kind FROM outpatient_money_movements WHERE visit_id = ?", String.class, visit
        )).containsExactlyInAnyOrder(expected);
    }

    private static Map<String, ?> item(UUID medication, int quantity) {
        return Map.of("medicationId", medication, "dosage", "Synthetic dose",
                "administrationRoute", "Synthetic route", "frequency", "Synthetic frequency",
                "quantity", quantity, "quantityUnit", "units");
    }

    private static Map<String, ?> decision(JsonNode review) {
        return Map.of("requestId", UUID.randomUUID(), "reviewToken", review.get("reviewToken").asString(),
                "conclusion", "Synthetic overall conclusion.");
    }

    private static String prescriptions(UUID encounter) {
        return ROOM_CARE + encounter + "/prescriptions";
    }

    private static String visitPath(UUID visit) {
        return INTAKE + "/visits/" + visit;
    }
}
