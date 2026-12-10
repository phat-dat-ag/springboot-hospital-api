package com.hospitalmanagement.hospital.outpatient;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named = "CLINICAL_PHARMACY_TESTS", matches = "true")
@SpringBootTest
@AutoConfigureMockMvc
class PharmacyPurchaseIntegrationTest extends ManagedOutpatientApiFixture {
    private static final String PHARMACY = INTAKE + "/pharmacy";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String url = Objects.requireNonNull(System.getenv("CLINICAL_PHARMACY_JDBC_URL"));

        if (!url.matches("jdbc:postgresql://[^/]+/clinical_pharmacy_test(?:\\?.*)?")) {
            throw new IllegalArgumentException(
                    "Use the dedicated clinical_pharmacy_test database"
            );
        }

        registry.add("spring.datasource.url", () -> url);
        registry.add(
                "spring.datasource.username",
                () -> System.getenv("CLINICAL_PHARMACY_DB_USER")
        );
        registry.add(
                "spring.datasource.password",
                () -> System.getenv("CLINICAL_PHARMACY_DB_PASSWORD")
        );
    }

    @Test
    void purchasesAnyTwoOfFivePrescriptionsWithoutChangingSettlement() throws Exception {
        Actor cashier = cashier();
        Actor operator = actor(3);
        Actor pharmacist = pharmacist();
        Actor admin = actor(5);

        Doctor doctor = doctor();

        UUID medication = medication();
        configure(medication, admin, 900);
        receive(medication, admin, "PRIMARY", 12);

        UUID first = room(operator);
        UUID second = room(operator);

        JsonNode paid = paid(cashier, List.of(first, second));

        UUID visit = id(paid, "id");
        UUID firstEncounter = open(paid, first, operator, doctor);
        List<UUID> prescriptions = new ArrayList<>();

        for (int index = 0; index < 3; index++) {
            prescriptions.add(signPrescription(firstEncounter, doctor, item(medication, 2)));
        }

        complete(firstEncounter, doctor);
        UUID secondEncounter = open(paid, second, operator, doctor);

        for (int index = 0; index < 2; index++) {
            prescriptions.add(signPrescription(secondEncounter, doctor, item(medication, 3)));
        }

        complete(secondEncounter, doctor);
        String settlement = settle(visit, doctor, cashier);

        get(pharmacy(visit), pharmacist)
                .andExpect(jsonPath("$.data.items.length()").value(5))
                .andExpect(jsonPath("$.data.items[*].roomId", hasItem(second.toString())));

        String firstPath = purchase(visit, prescriptions.get(0));
        String secondPath = purchase(visit, prescriptions.get(4));
        JsonNode firstReview = review(firstPath, pharmacist);

        post(firstPath + "/sale", pharmacist, confirmation(firstReview))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.paidVnd").value(1800))
                .andExpect(jsonPath("$.data.items[0].item.quantity").value(2.0));
        post(secondPath + "/sale", pharmacist, confirmation(review(secondPath, pharmacist)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.paidVnd").value(2700))
                .andExpect(jsonPath("$.data.items[0].item.quantity").value(3.0));

        get(pharmacy(visit), pharmacist)
                .andExpect(jsonPath("$.data.items[*].purchaseStatus",
                        containsInAnyOrder("available", "available", "available", "dispensed", "dispensed")
                ));

        assertThat(settlementSnapshot(visit)).isEqualTo(settlement);
        assertThat(stock(medication)).isEqualByComparingTo("7");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM outpatient_money_movements WHERE visit_id = ?
                """, Integer.class, visit)).isEqualTo(1);
    }

    @Test
    void settlementIsFinalWithoutPurchaseAndPharmacyChecksScopeAndPrescriptionState() throws Exception {
        Actor cashier = cashier();
        Actor operator = actor(3);
        Actor pharmacist = pharmacist();

        Doctor doctor = doctor();

        UUID medication = medication();
        UUID room = room(operator);

        JsonNode paid = paid(cashier, List.of(room));

        UUID visit = id(paid, "id");
        UUID encounter = open(paid, room, operator, doctor);
        UUID original = signPrescription(encounter, doctor, item(medication, 2));
        UUID draft = draft(encounter, doctor, List.of(item(medication, 1)));

        get(pharmacy(visit), pharmacist).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PHARMACY_SETTLEMENT_REQUIRED"));
        post(purchase(visit, draft) + "/sale", pharmacist,
                Map.of("requestId", UUID.randomUUID(), "reviewToken", "0".repeat(64)))
                .andExpect(status().isConflict());
        post(rx(encounter, draft) + "/discard", doctor.actor(),
                Map.of("expectedRevision", 0, "reason", "Synthetic abandoned draft"))
                .andExpect(status().isOk());
        JsonNode replacement = data(post(rx(encounter, original) + "/replacement", doctor.actor(),
                Map.of("requestId", UUID.randomUUID(), "reason", "Synthetic replacement",
                        "items", List.of(item(medication, 3))))
                .andExpect(status().isCreated()));

        UUID current = id(replacement, "id");
        complete(encounter, doctor);
        String settlement = settle(visit, doctor, cashier);

        get(pharmacy(visit), cashier).andExpect(status().isForbidden());
        get(purchase(visit, current) + "/review", operator).andExpect(status().isForbidden());
        post(purchase(visit, current) + "/sale", cashier, Map.of(
                "requestId", UUID.randomUUID(), "reviewToken", "0".repeat(64)
        )).andExpect(status().isForbidden());
        get(purchase(visit, original) + "/review", pharmacist).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PHARMACY_PRESCRIPTION_INELIGIBLE"));
        get(purchase(visit, draft) + "/review", pharmacist).andExpect(status().isConflict());
        get(pharmacy(visit), pharmacist)
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].prescriptionId").value(current.toString()));
        get(purchase(visit, current) + "/sale", pharmacist).andExpect(status().isNotFound());
        assertThat(countSales(visit)).isZero();
        assertThat(settlementSnapshot(visit)).isEqualTo(settlement);
    }

    @Test
    void shortagesAndAuditFailureRollBackTheFullPrescription() throws Exception {
        Actor admin = actor(5);
        Actor pharmacist = pharmacist();

        UUID medicine = medication();
        UUID scarce = medication();

        configure(medicine, admin, 700);
        configure(scarce, admin, 800);

        receive(medicine, admin, "AVAILABLE", 10);
        receive(scarce, admin, "FIRST", 3, "2098-01-01");

        SettledPrescription prescription = settled(List.of(
                item(medicine, 2), item(scarce, 2), item(scarce, 2)
        ));
        String path = purchase(prescription.visit(), prescription.id());
        JsonNode blocked = review(path, pharmacist);

        assertThat(blocked.get("canPurchase").asBoolean()).isFalse();
        assertThat(blocked.get("blockers").size()).isEqualTo(2);

        Map<String, Object> command = confirmation(blocked);

        post(path + "/sale", pharmacist, command).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.details[*].code", hasItem("PHARMACY_INSUFFICIENT_STOCK")));

        assertThat(countSales(prescription.visit())).isZero();
        assertThat(stock(medicine)).isEqualByComparingTo("10");
        assertThat(stock(scarce)).isEqualByComparingTo("3");

        receive(scarce, admin, "SECOND", 5);
        injectAuditFailure();

        try {
            post(path + "/sale", pharmacist, command).andExpect(status().is5xxServerError());

            assertThat(countSales(prescription.visit())).isZero();
            assertThat(deductions(scarce)).isZero();
            assertThat(stock(scarce)).isEqualByComparingTo("8");
            assertThat(stock(medicine)).isEqualByComparingTo("10");
        } finally {
            jdbc.execute("DROP TRIGGER synthetic_pharmacy_audit_failure ON clinical_audit_logs");
            jdbc.execute("DROP FUNCTION synthetic_pharmacy_audit_failure()");
        }

        post(path + "/sale", pharmacist, command).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.paidVnd").value(4600))
                .andExpect(jsonPath("$.data.items.length()").value(3));
        assertThat(stock(scarce)).isEqualByComparingTo("4");
        assertThat(deductions(scarce)).isEqualTo(3);
    }

    @Test
    void stalePricesRequireReviewAndAnExactConcurrentRetryKeepsTheReceipt() throws Exception {
        Actor admin = actor(5);
        Actor pharmacist = pharmacist();

        UUID medication = medication();

        configure(medication, admin, 1250);
        receive(medication, admin, "PRICE", 5);
        SettledPrescription prescription = settled(List.of(item(medication, 2)));
        String path = purchase(prescription.visit(), prescription.id());

        var old = confirmation(review(path, pharmacist));
        configure(medication, admin, 1500);

        post(path + "/sale", pharmacist, old).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PHARMACY_REVIEW_STALE"));

        var command = confirmation(review(path, pharmacist));
        var injected = new HashMap<>(command);

        injected.put("quantity", 1);
        post(path + "/sale", pharmacist, injected).andExpect(status().isBadRequest());

        assertThat(race(
                () -> post(path + "/sale", pharmacist, command).andReturn().getResponse().getStatus(),
                () -> post(path + "/sale", pharmacist, command).andReturn().getResponse().getStatus()
        )).containsExactlyInAnyOrder(200, 201);
        configure(medication, admin, 1750);
        post(path + "/sale", pharmacist, command).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.paidVnd").value(3000));
        get(path + "/sale", pharmacist).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].unitPriceVnd").value(1500))
                .andExpect(jsonPath("$.data.paidVnd").value(3000));

        var second = new HashMap<>(command);

        second.put("requestId", UUID.randomUUID());
        post(path + "/sale", pharmacist, second).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PHARMACY_ALREADY_DISPENSED"));
        assertThat(deductions(medication)).isEqualTo(1);
        assertThat(stock(medication)).isEqualByComparingTo("3");
    }

    @Test
    void competingVisitsCannotOversellTheSameStock() throws Exception {
        Actor admin = actor(5);
        Actor pharmacist = pharmacist();

        UUID medication = medication();

        configure(medication, admin, 2000);
        receive(medication, admin, "LIMITED", 3);

        SettledPrescription first = settled(List.of(item(medication, 3)));
        SettledPrescription second = settled(List.of(item(medication, 3)));

        String firstPath = purchase(first.visit(), first.id());
        String secondPath = purchase(second.visit(), second.id());

        var firstCommand = confirmation(review(firstPath, pharmacist));
        var secondCommand = confirmation(review(secondPath, pharmacist));
        var outcomes = race(
                () -> post(firstPath + "/sale", pharmacist, firstCommand)
                        .andReturn().getResponse().getStatus(),
                () -> post(secondPath + "/sale", pharmacist, secondCommand)
                        .andReturn().getResponse().getStatus()
        );

        assertThat(outcomes).containsExactlyInAnyOrder(201, 409);
        assertThat(stock(medication)).isEqualByComparingTo("0");
        assertThat(deductions(medication)).isEqualTo(1);
        assertThat(countSales(first.visit()) + countSales(second.visit())).isEqualTo(1);
    }

    @Test
    void expiredLotsRemainRecordedAndCannotCoverDispensing() throws Exception {
        Actor admin = actor(5);
        Actor pharmacist = pharmacist();

        UUID medication = medication();

        configure(medication, admin, 1200);
        UUID expired = jdbc.queryForObject("""
                INSERT INTO pharmacy_stock_lots(medication_id, lot_number, expires_on)
                VALUES (?, 'EXPIRED', DATE '2000-01-01') RETURNING id
                """, UUID.class, medication);
        jdbc.update("""
                INSERT INTO pharmacy_stock_movements(
                    lot_id, medication_id, receipt_request_id, quantity_delta, actor_user_id)
                VALUES (?, ?, ?, 10, ?)
                """, expired, medication, UUID.randomUUID(), admin.id());
        SettledPrescription prescription = settled(List.of(item(medication, 2)));
        String path = purchase(prescription.visit(), prescription.id());
        var command = confirmation(review(path, pharmacist));

        post(path + "/sale", pharmacist, command).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.details[*].code", hasItem("PHARMACY_INSUFFICIENT_STOCK")));
        receive(medication, admin, "FRESH", 2);
        post(path + "/sale", pharmacist, command).andExpect(status().isCreated());
        assertThat(jdbc.queryForObject("""
                SELECT on_hand FROM pharmacy_stock_lots WHERE id = ?
                """, BigDecimal.class, expired)).isEqualByComparingTo("10");
    }

    @Test
    void reportsUnpricedAndUnmappedItemsWithoutSubstitution() throws Exception {
        Actor admin = actor(5);
        Actor pharmacist = pharmacist();

        UUID unpriced = medication();
        UUID unmapped = medication();

        send(put(PHARMACY + "/catalog/" + unmapped), admin,
                Map.of("stockUnit", "bottle", "unitPriceVnd", 2000)).andExpect(status().isOk());
        SettledPrescription prescription = settled(List.of(item(unpriced, 1), item(unmapped, 1)));
        String path = purchase(prescription.visit(), prescription.id());

        get(path + "/review", pharmacist).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.blockers[*].code",
                        containsInAnyOrder("PHARMACY_PRICE_UNAVAILABLE", "PHARMACY_STOCK_UNIT_MISMATCH")))
                .andExpect(jsonPath("$.data.canPurchase").value(false));
    }

    private Actor pharmacist() {
        Actor actor = actor(3);
        jdbc.update("""
                INSERT INTO pharmacy_staff_assignments(staff_user_id, assigned_by_user_id)
                VALUES (?, gen_random_uuid())
                """, actor.id());

        return actor;
    }

    private UUID medication() {
        UUID category = UUID.randomUUID();
        UUID medication = UUID.randomUUID();

        jdbc.update("INSERT INTO medication_categories(id, code, name) VALUES (?, ?, 'Synthetic')",
                category, category.toString());
        jdbc.update("""
                INSERT INTO medications(id, category_id, code, generic_name, dosage_form, strength)
                VALUES (?, ?, ?, 'Synthetic drug', 'Synthetic form', 'Synthetic strength')
                """, medication, category, medication.toString());

        return medication;
    }

    private void configure(UUID medication, Actor admin, long price) throws Exception {
        send(put(PHARMACY + "/catalog/" + medication), admin,
                Map.of("stockUnit", "tablet", "unitPriceVnd", price)).andExpect(status().isOk());
    }

    private void receive(UUID medication, Actor admin, String lot, int quantity) throws Exception {
        receive(medication, admin, lot, quantity, "2099-01-01");
    }

    private void receive(UUID medication, Actor admin, String lot, int quantity, String expiry)
            throws Exception {
        String path = PHARMACY + "/catalog/" + medication + "/stock-receipts";
        var command = Map.of("requestId", UUID.randomUUID(), "lotNumber", lot,
                "expiresOn", expiry, "quantity", quantity);
        post(path, admin, command).andExpect(status().isCreated());
        post(path, admin, command).andExpect(status().isOk());
    }

    private SettledPrescription settled(List<Map<String, Object>> items) throws Exception {
        Actor cashier = cashier();
        Actor operator = actor(3);
        Doctor doctor = doctor();
        UUID room = room(operator);
        JsonNode paid = paid(cashier, List.of(room));
        UUID visit = id(paid, "id");
        UUID encounter = open(paid, room, operator, doctor);
        UUID prescription = draft(encounter, doctor, items);
        sign(encounter, prescription, doctor);
        complete(encounter, doctor);
        settle(visit, doctor, cashier);

        return new SettledPrescription(visit, prescription);
    }

    private JsonNode paid(Actor cashier, List<UUID> rooms) throws Exception {
        Actor registrar = actor(3);

        return pay(registrar, cashier, issueAndCall(registrar, "NON_BHYT"), rooms, "SERVICE");
    }

    private UUID open(JsonNode paid, UUID room, Actor operator, Doctor doctor) throws Exception {
        UUID encounter = id(roomFrom(paid, room), "encounterId");
        call(room, operator);
        assign(id(paid, "id"), encounter, operator, doctor);
        post(ROOM_CARE + encounter + "/arrival", operator, null).andExpect(status().isOk());
        post(ROOM_CARE + encounter + "/start", doctor.actor(), null).andExpect(status().isOk());

        return encounter;
    }

    private UUID signPrescription(UUID encounter, Doctor doctor, Map<String, Object> item)
            throws Exception {
        UUID prescription = draft(encounter, doctor, List.of(item));
        sign(encounter, prescription, doctor);

        return prescription;
    }

    private UUID draft(UUID encounter, Doctor doctor, List<Map<String, Object>> items) throws Exception {
        UUID id = UUID.randomUUID();
        post(ROOM_CARE + encounter + "/prescriptions", doctor.actor(),
                Map.of("requestId", id, "items", items)).andExpect(status().isCreated());

        return id;
    }

    private void sign(UUID encounter, UUID prescription, Doctor doctor) throws Exception {
        post(rx(encounter, prescription) + "/signature", doctor.actor(), Map.of("expectedRevision", 0))
                .andExpect(status().isOk());
    }

    private void complete(UUID encounter, Doctor doctor) throws Exception {
        writeChart(encounter, doctor.actor(), null);
        post(ROOM_CARE + encounter + "/completion", doctor.actor(), null).andExpect(status().isOk());
    }

    private String settle(UUID visit, Doctor doctor, Actor cashier) throws Exception {
        String path = INTAKE + "/visits/" + visit;
        JsonNode clinical = data(get(path + "/finalization-review", doctor.actor())
                .andExpect(status().isOk()));
        post(path + "/finalization", doctor.actor(), Map.of(
                "requestId", UUID.randomUUID(), "reviewToken", clinical.get("reviewToken").asText(),
                "conclusion", "Synthetic overall conclusion"
        )).andExpect(status().isCreated());
        JsonNode financial = data(get(path + "/settlement-review", cashier).andExpect(status().isOk()));
        post(path + "/settlement", cashier, confirmation(financial)).andExpect(status().isCreated());

        return settlementSnapshot(visit);
    }

    private JsonNode review(String path, Actor pharmacist) throws Exception {
        return data(get(path + "/review", pharmacist).andExpect(status().isOk()));
    }

    private static Map<String, Object> confirmation(JsonNode review) {
        return Map.of("requestId", UUID.randomUUID(), "reviewToken", review.get("reviewToken").asText());
    }

    private static Map<String, Object> item(UUID medication, int quantity) {
        return Map.of("medicationId", medication, "dosage", "Synthetic dose",
                "administrationRoute", "Synthetic route", "frequency", "Synthetic frequency",
                "quantity", quantity, "quantityUnit", "tablet");
    }

    private String settlementSnapshot(UUID visit) {
        return jdbc.queryForObject("""
                SELECT to_jsonb(s)::text FROM outpatient_settlements s WHERE visit_id = ?
                """, String.class, visit);
    }

    private int countSales(UUID visit) {
        return jdbc.queryForObject("SELECT count(*) FROM pharmacy_sales WHERE visit_id = ?",
                Integer.class, visit);
    }

    private int deductions(UUID medication) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM pharmacy_stock_movements WHERE medication_id = ? AND sale_id IS NOT NULL
                """, Integer.class, medication);
    }

    private BigDecimal stock(UUID medication) {
        return jdbc.queryForObject("""
                SELECT coalesce(sum(on_hand), 0) FROM pharmacy_stock_lots WHERE medication_id = ?
                """, BigDecimal.class, medication);
    }

    private void injectAuditFailure() {
        jdbc.execute("""
                CREATE FUNCTION synthetic_pharmacy_audit_failure() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.reason_code = 'pharmacy_prescription_dispensed' THEN
                        RAISE EXCEPTION 'Synthetic pharmacy audit failure';
                    END IF;
                    RETURN NEW;
                END;
                $$;
                """);
        jdbc.execute("""
                CREATE TRIGGER synthetic_pharmacy_audit_failure BEFORE INSERT ON clinical_audit_logs
                FOR EACH ROW EXECUTE FUNCTION synthetic_pharmacy_audit_failure()
                """);
    }

    private static String pharmacy(UUID visit) {
        return PHARMACY + "/visits/" + visit + "/prescriptions";
    }

    private static String purchase(UUID visit, UUID prescription) {
        return pharmacy(visit) + "/" + prescription;
    }

    private static String rx(UUID encounter, UUID prescription) {
        return ROOM_CARE + encounter + "/prescriptions/" + prescription;
    }

    private record SettledPrescription(
            UUID visit,

            UUID id
    ) {
    }
}
