package com.hospitalmanagement.hospital;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Opt-in, server-free tests against a dedicated empty PostgreSQL database.
 */
@EnabledIfEnvironmentVariable(named = "CLINICAL_DATABASE_TESTS", matches = "true")
class ClinicalSchemaMigrationTest {
    private static final Set<String> EXPECTED_TABLES = Set.of(
            "patients", "patient_contacts", "patient_allergies",
            "patient_medical_histories", "doctors", "specialties",
            "doctor_specialties", "medical_encounters", "vital_signs",
            "clinical_notes", "encounter_status_histories", "follow_up_plans",
            "diagnosis_codes", "encounter_diagnoses", "diagnosis_histories",
            "lab_test_categories", "lab_tests", "lab_orders", "lab_order_items",
            "lab_results", "medication_categories", "medications",
            "prescriptions", "prescription_items", "prescription_histories",
            "medical_attachments", "clinical_audit_logs",
            "medical_record_access_logs", "encounter_registration_keys",
            "outpatient_rooms", "outpatient_visits", "examination_rates",
            "outpatient_finalizations", "outpatient_queue_counters", "outpatient_tickets",
            "outpatient_ticket_events", "ancillary_services", "ancillary_orders",
            "ancillary_result_revisions", "outpatient_money_movements", "ancillary_authorizations",
            "ancillary_authorization_orders", "outpatient_charges", "outpatient_settlements",
            "pharmacy_sales", "pharmacy_sale_items", "ancillary_order_events",
            "outpatient_room_staff_assignments", "outpatient_cashier_assignments",
            "outpatient_examination_payment_items", "outpatient_reception_calls",
            "outpatient_room_operator_assignments", "outpatient_room_doctor_events",
            "outpatient_room_calls", "ancillary_staff_assignments",
            "ancillary_performances", "ancillary_result_drafts",
            "outpatient_departments", "outpatient_doctor_departments",
            "outpatient_shifts", "outpatient_doctor_schedules",
            "outpatient_room_awaited_orders", "clinical_conclusion_templates",
            "ancillary_tariffs", "outpatient_administrative_closures",
            "pharmacy_staff_assignments", "pharmacy_products", "pharmacy_stock_lots",
            "pharmacy_stock_movements", "ancillary_work_starts"
    );

    private static Flyway flyway;

    @BeforeAll
    static void migrateEmptyDatabase() throws Exception {
        try (Connection connection = connect();
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("""
                     SELECT count(*) FROM information_schema.tables
                     WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
                     """)) {
            result.next();
            assertThat(result.getInt(1))
                    .as("Use a dedicated EMPTY test database, never clinical_db")
                    .isZero();
        }

        var configuration = Flyway.configure()
                .dataSource(
                        requiredEnvironment("CLINICAL_TEST_JDBC_URL"),
                        requiredEnvironment("CLINICAL_TEST_DB_USER"),
                        requiredEnvironment("CLINICAL_TEST_DB_PASSWORD")
                )
                .locations("classpath:db/migration")
                .defaultSchema("public")
                .cleanDisabled(true)
                .baselineOnMigrate(false);

        assertThat(configuration.target("20").load().migrate().migrationsExecuted).isEqualTo(20);
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.execute("""
                    INSERT INTO patients(medical_record_number, given_name)
                    VALUES ('UPGRADE-1', 'Synthetic'), ('UPGRADE-2', 'Synthetic');
                    INSERT INTO outpatient_queue_counters(clinic_date, reception_queue, last_number)
                    VALUES ('2039-01-01', 'bhyt', 999);
                    SELECT issue_outpatient_ticket(
                        '42000000-0000-0000-0000-000000000001', '2039-01-01', 'bhyt',
                        NULL, NULL, NULL, '42000000-0000-0000-0000-000000000002'
                    )
                    """);
        }

        assertThat(configuration.target("23")
                .load()
                .migrate().migrationsExecuted
        ).isEqualTo(3);

        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            executeFixture(statement, "/db/outpatient_upgrade_seed.sql");
            statement.execute("""
                    WITH code AS (
                        INSERT INTO diagnosis_codes(coding_system, system_version, code, description)
                        VALUES ('SYNTHETIC', '1', 'UPGRADE-DX', 'Previous diagnosis label')
                        RETURNING id
                    )
                    INSERT INTO encounter_diagnoses(encounter_id, diagnosis_code_id, diagnosing_doctor_id)
                    SELECT encounter.id, code.id, encounter.doctor_id
                    FROM medical_encounters encounter CROSS JOIN code
                    WHERE encounter.encounter_number = 'UPGRADE-001'
                    """);
        }

        assertThat(configuration.target("25").load().migrate().migrationsExecuted).isEqualTo(2);
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            seedHistoricallySettledVisit(statement);
        }

        assertThat(configuration.target("27").load().migrate().migrationsExecuted).isEqualTo(2);

        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.execute("""
                    INSERT INTO pharmacy_sales(prescription_id, encounter_id, visit_id,
                        actor_user_id, request_key)
                    SELECT p.id, p.encounter_id, e.visit_id, p.signed_by_user_id, 'phase6-upgrade-sale'
                    FROM prescriptions p JOIN medical_encounters e ON e.id = p.encounter_id
                    WHERE p.prescription_number = 'PHASE6-UPGRADE-RX';
                    
                    INSERT INTO pharmacy_sale_items(sale_id, prescription_id, prescription_item_id,
                        quantity, unit_price_vnd)
                    SELECT sale.id, sale.prescription_id, i.id, i.quantity, 2000
                    FROM pharmacy_sales sale JOIN prescription_items i USING (prescription_id)
                    WHERE sale.request_key = 'phase6-upgrade-sale';
                    
                    UPDATE pharmacy_sales SET paid_vnd = 6000, completed_at = clock_timestamp(),
                        payment_reference = 'Synthetic existing receipt'
                    WHERE request_key = 'phase6-upgrade-sale';
                    """);
        }

        assertThat(configuration.target("28").load().migrate().migrationsExecuted).isEqualTo(1);
        String beforeDepartureMigration = historicalSnapshot();

        flyway = configuration.target("latest").load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
        assertThat(historicalSnapshot()).isEqualTo(beforeDepartureMigration);
    }

    private static String historicalSnapshot() throws SQLException {
        try (Connection connection = connect();
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("""
                     SELECT jsonb_build_object(
                         'encounters', (SELECT jsonb_agg(to_jsonb(e) - 'departure_note' ORDER BY id)
                             FROM medical_encounters e),
                         'finalizations', (SELECT jsonb_agg(to_jsonb(f) ORDER BY visit_id)
                             FROM outpatient_finalizations f),
                         'settlements', (SELECT jsonb_agg(to_jsonb(s) ORDER BY visit_id)
                             FROM outpatient_settlements s),
                         'sales', (SELECT jsonb_agg(to_jsonb(p) ORDER BY id) FROM pharmacy_sales p)
                     )::text
                     """)) {
            assertThat(result.next()).isTrue();

            return result.getString(1);
        }
    }

    private static void seedHistoricallySettledVisit(Statement statement) throws SQLException {
        statement.execute("""
                DO $$
                DECLARE
                    actor uuid;
                    patient uuid;
                    doctor uuid;
                    room uuid;
                    rate uuid;
                    visit uuid;
                    encounter uuid;
                    payment uuid;
                    category uuid;
                    medication uuid;
                    prescription uuid;
                BEGIN
                    SELECT id, patient_id, doctor_id INTO encounter, patient, doctor
                    FROM medical_encounters WHERE encounter_number = 'UPGRADE-001';
                    SELECT external_user_id INTO actor FROM doctors WHERE id = doctor;
                    INSERT INTO outpatient_rooms(code, name) VALUES ('PHASE5-UPGRADE', 'Synthetic')
                        RETURNING id INTO room;
                    INSERT INTO examination_rates(payment_category, effective_dates,
                        unit_price_vnd, recorded_by_user_id)
                    VALUES ('service', daterange('2032-03-01', '2032-03-02'), 44000, actor)
                        RETURNING id INTO rate;
                    INSERT INTO outpatient_visits(patient_id, payment_category, registration_date,
                        registered_by_user_id) VALUES (patient, 'service', '2032-03-01', actor)
                        RETURNING id INTO visit;
                    INSERT INTO medical_encounters(encounter_number, patient_id, doctor_id, visit_id,
                        room_id, payment_category, examination_rate_id, examination_price_vnd)
                    VALUES ('PHASE5-UPGRADE', patient, doctor, visit, room, 'service', rate, 44000)
                        RETURNING id INTO encounter;
                    INSERT INTO outpatient_money_movements(visit_id, kind, amount_vnd,
                        actor_user_id, request_key)
                    VALUES (visit, 'examination_payment', 44000, actor, 'phase5-upgrade-exam')
                        RETURNING id INTO payment;
                    INSERT INTO outpatient_examination_payment_items VALUES (encounter, visit, payment);
                    UPDATE medical_encounters SET status = 'in_progress', started_at = now()
                    WHERE id = encounter;
                    INSERT INTO medication_categories(code, name) VALUES ('UPGRADE-RX6', 'Synthetic')
                        RETURNING id INTO category;
                    INSERT INTO medications(category_id, code, generic_name, dosage_form, strength)
                    VALUES (category, 'UPGRADE-RX6', 'Synthetic', 'Tablet', 'Synthetic')
                        RETURNING id INTO medication;
                    INSERT INTO prescriptions(prescription_number, encounter_id,
                        prescribing_doctor_id, creation_digest)
                    VALUES ('PHASE6-UPGRADE-RX', encounter, doctor, repeat('6', 64))
                        RETURNING id INTO prescription;
                    INSERT INTO prescription_items(prescription_id, medication_id, item_number, dosage,
                        administration_route, frequency, quantity, quantity_unit, medication_snapshot)
                    VALUES (prescription, medication, 1, 'Synthetic', 'Synthetic', 'Synthetic', 3,
                        'tablet', jsonb_build_object('id', medication, 'genericName', 'Synthetic'));
                    UPDATE prescriptions SET status = 'signed', signed_at = clock_timestamp(),
                        signed_by_user_id = actor WHERE id = prescription;
                    UPDATE medical_encounters SET status = 'completed',
                        ended_at = now(), clinical_conclusion = 'Stored room conclusion',
                        resolved_at = now(), resolved_by_user_id = actor WHERE id = encounter;
                    INSERT INTO outpatient_finalizations(visit_id, closing_encounter_id,
                        conclusion_encounter_id, finalized_by_user_id, finalized_by_doctor_id,
                        request_id, review_token, conclusion, evidence)
                    VALUES (visit, encounter, encounter, actor, doctor, gen_random_uuid(),
                        repeat('a', 64), 'Stored overall conclusion', '{}'::jsonb);
                    INSERT INTO outpatient_charges(visit_id, examination_encounter_id,
                        patient_pay_vnd, bhyt_covered_vnd, actor_user_id, request_key)
                    VALUES (visit, encounter, 44000, 0, actor, 'phase5-upgrade-charge');
                    INSERT INTO outpatient_settlements(visit_id, patient_due_vnd, bhyt_covered_vnd,
                        previously_paid_vnd, cashier_user_id) VALUES (visit, 44000, 0, 44000, actor);
                END $$;
                """);
    }

    @Test
    void preservesTheExistingVersionTwentySevenPharmacyReceipt() throws SQLException {
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            assertThat(strings(statement, """
                    SELECT sale.payment_reference FROM pharmacy_sales sale
                    JOIN pharmacy_sale_items line ON line.sale_id = sale.id
                    JOIN outpatient_settlements settlement ON settlement.visit_id = sale.visit_id
                    JOIN prescriptions p ON p.id = sale.prescription_id
                    WHERE sale.request_key = 'phase6-upgrade-sale' AND sale.completed_at IS NOT NULL
                      AND sale.paid_vnd = 6000 AND sale.review_token IS NULL
                      AND line.unit_price_vnd = 2000 AND line.quantity = 3
                      AND p.status = 'signed'
                      AND NOT EXISTS (
                          SELECT 1 FROM pharmacy_stock_movements movement WHERE movement.sale_id = sale.id
                      )
                    """)).containsExactly("Synthetic existing receipt");
        }
    }

    @Test
    void preservesPopulatedVersionTwentyFiveSettlement() throws SQLException {
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            assertThat(strings(statement, """
                    SELECT f.conclusion FROM outpatient_finalizations f
                    JOIN outpatient_settlements s ON s.visit_id = f.visit_id
                    JOIN outpatient_money_movements m ON m.visit_id = f.visit_id
                    JOIN outpatient_examination_payment_items item ON item.movement_id = m.id
                    WHERE m.request_key = 'phase5-upgrade-exam' AND m.amount_vnd = 44000
                        AND s.patient_due_vnd = 44000 AND s.previously_paid_vnd = 44000
                        AND s.request_id IS NULL
                    """)).containsExactly("Stored overall conclusion");
        }
    }

    @Test
    void preservesVersionTwentyThreeClinicalDocumentation() throws SQLException {
        try (
                Connection connection = connect();
                Statement statement = connection.createStatement()
        ) {
            statement.executeUpdate("""
                    UPDATE diagnosis_codes SET description = 'New diagnosis label' WHERE code = 'UPGRADE-DX'
                    """);

            try (
                    ResultSet result = statement.executeQuery("""
                            SELECT e.clinical_conclusion, e.conclusion_template_code,
                                   n.content, n.status, d.catalog_description
                            FROM medical_encounters e
                            JOIN clinical_notes n ON n.encounter_id = e.id
                            JOIN encounter_diagnoses d ON d.encounter_id = e.id
                            WHERE e.encounter_number = 'UPGRADE-001'
                            """)
            ) {
                assertThat(result.next()).isTrue();
                assertThat(result.getString("clinical_conclusion")).isEqualTo("Synthetic conclusion");
                assertThat(result.getString("conclusion_template_code")).isNull();
                assertThat(result.getString("content")).isEqualTo("Synthetic before upgrade");
                assertThat(result.getString("status")).isEqualTo("signed");
                assertThat(result.getString("catalog_description")).isEqualTo("Previous diagnosis label");
            }
        }
    }

    @Test
    void createsExactlyExpectedTablesWithPrimaryAndForeignKeys() throws SQLException {
        try (Connection connection = connect();
             Statement statement = connection.createStatement()) {
            Set<String> tables = strings(statement, """
                    SELECT table_name FROM information_schema.tables
                    WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
                        AND table_name <> 'flyway_schema_history'
                    """);
            assertThat(tables).isEqualTo(EXPECTED_TABLES);

            Set<String> primaryKeys = strings(statement, """
                    SELECT table_name FROM information_schema.table_constraints
                    WHERE table_schema = 'public' AND constraint_type = 'PRIMARY KEY'
                        AND table_name <> 'flyway_schema_history'
                    """);
            assertThat(primaryKeys).isEqualTo(EXPECTED_TABLES);

            Set<String> foreignKeyOwners = strings(statement, """
                    SELECT table_name FROM information_schema.table_constraints
                    WHERE table_schema = 'public' AND constraint_type = 'FOREIGN KEY'
                    """);
            Set<String> expectedOwners = new HashSet<>(EXPECTED_TABLES);
            expectedOwners.removeAll(Set.of(
                    "patients", "doctors", "specialties", "diagnosis_codes",
                    "lab_test_categories", "medication_categories",
                    "examination_rates", "outpatient_cashier_assignments",
                    "outpatient_departments", "outpatient_shifts",
                    "clinical_conclusion_templates", "pharmacy_staff_assignments"
            ));
            assertThat(foreignKeyOwners).isEqualTo(expectedOwners);

            assertThat(strings(statement, """
                    SELECT conname FROM pg_constraint
                    WHERE contype = 'f' AND connamespace = 'public'::regnamespace
                        AND (confdeltype <> 'a' OR confupdtype <> 'a'
                            OR confrelid NOT IN (
                                SELECT oid FROM pg_class
                                WHERE relnamespace = 'public'::regnamespace))
                    """)).isEmpty();
        }
    }

    @Test
    void preservesHistoricalPatientAndTicketNumbersOnUpgrade() throws SQLException {
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            assertThat(strings(statement, """
                    SELECT medical_record_number FROM patients
                    WHERE medical_record_number IN ('UPGRADE-1', 'UPGRADE-2')
                      AND citizen_id_number IS NULL AND health_insurance_number IS NULL
                    """)).containsExactlyInAnyOrder("UPGRADE-1", "UPGRADE-2");

            assertThat(strings(statement, """
                    SELECT ticket_number::text FROM outpatient_tickets
                    WHERE id = '42000000-0000-0000-0000-000000000001'
                      AND reception_display_number IS NULL
                    """)).containsExactly("1000");

            connection.setAutoCommit(false);
            try {
                assertThat(strings(statement, """
                        SELECT reception_display_number::text FROM issue_outpatient_ticket(
                            gen_random_uuid(), '2039-01-01', 'bhyt', NULL, NULL, NULL, gen_random_uuid()
                        )
                        """)).containsExactly("1001");
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    void enforcesClinicalIntegrityAndTimestampPolicies() throws Exception {
        try (Connection connection = connect();
             Statement statement = connection.createStatement();
             var stream = Objects.requireNonNull(
                     getClass().getResourceAsStream("/db/clinical_schema_checks.sql")
             )) {
            connection.setAutoCommit(false);
            try {
                statement.execute(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
                executeFixture(statement, "/db/outpatient_foundation_checks.sql");
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    void validatesChecksumsAndSecondMigrationMakesNoChanges() {
        assertThat(flyway.validateWithResult().validationSuccessful).isTrue();
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        assertThat(flyway.info().pending()).isEmpty();
    }

    @Test
    void rejectsAnIdempotencyClaimWithoutItsEncounterAtCommit() throws SQLException {
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            try {
                statement.executeUpdate("""
                        INSERT INTO encounter_registration_keys (
                            actor_user_id, idempotency_key, request_digest, encounter_id
                        ) VALUES (
                            gen_random_uuid(), 'test-key', decode(repeat('ab', 32), 'hex'),
                            gen_random_uuid()
                        )
                        """);
                assertThatThrownBy(connection::commit)
                        .isInstanceOfSatisfying(SQLException.class, failure ->
                                assertThat(failure.getSQLState()).isEqualTo("23503"));
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "CLINICAL_UPGRADE_JDBC_URL", matches = ".+")
    void upgradesPopulatedVersionElevenWithoutRewritingClinicalHistory() throws Exception {
        String url = requiredEnvironment("CLINICAL_UPGRADE_JDBC_URL");

        assertThat(url).matches("jdbc:postgresql://[^/]+/clinical_upgrade_test(?:\\?.*)?");

        var configuration = Flyway.configure()
                .dataSource(
                        url,
                        requiredEnvironment("CLINICAL_TEST_DB_USER"),
                        requiredEnvironment("CLINICAL_TEST_DB_PASSWORD")
                )
                .locations("classpath:db/migration")
                .defaultSchema("public")
                .cleanDisabled(true)
                .baselineOnMigrate(false);
        assertThat(configuration.target("11").load().migrate().migrationsExecuted).isEqualTo(11);
        try (Connection connection = DriverManager.getConnection(
                url,
                requiredEnvironment("CLINICAL_TEST_DB_USER"),
                requiredEnvironment("CLINICAL_TEST_DB_PASSWORD")
        ); Statement statement = connection.createStatement()) {
            executeFixture(statement, "/db/outpatient_upgrade_seed.sql");

            assertThat(configuration.target("19").load().migrate().migrationsExecuted).isEqualTo(8);
            executeFixture(statement, "/db/outpatient_upgrade_checks.sql");
            executeFixture(statement, "/db/outpatient_finalization_race_seed.sql");
            statement.executeUpdate("""
                    INSERT INTO outpatient_finalizations (
                        visit_id, closing_encounter_id, conclusion_encounter_id,
                        finalized_by_user_id, conclusion
                    ) SELECT visit_id, id, id, resolved_by_user_id, clinical_conclusion
                    FROM medical_encounters WHERE encounter_number = 'FINALIZATION-RACE'
                    """);
            Flyway upgraded = configuration.target("20").load();
            assertThat(upgraded.migrate().migrationsExecuted).isEqualTo(1);
            assertThat(upgraded.validateWithResult().validationSuccessful).isTrue();
            try (ResultSet result = statement.executeQuery("""
                    SELECT EXISTS (
                        SELECT 1 FROM outpatient_finalizations WHERE conclusion = 'Race fixture'
                          AND finalized_by_doctor_id IS NULL AND evidence IS NULL
                    ) AND EXISTS (
                        SELECT 1 FROM prescriptions p JOIN prescription_items i ON i.prescription_id = p.id
                        WHERE p.prescription_number = 'UPGRADE-RX' AND p.status = 'signed'
                          AND i.quantity = 2 AND i.medication_snapshot IS NULL
                    ) AS historical_evidence_preserved
                    """)) {
                assertThat(result.next()).isTrue();
                assertThat(result.getBoolean("historical_evidence_preserved")).isTrue();
            }
        }
    }

    @Test
    void allocatesDistinctTicketsOnConcurrentRequestsToTheSameQueue() throws Exception {
        String issueTicket = """
                SELECT (issue_outpatient_ticket(gen_random_uuid(), DATE '2034-04-16',
                    'priority', NULL, NULL, NULL, gen_random_uuid())).ticket_number
                """;
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> allocateTicket(issueTicket));
            var second = executor.submit(() -> allocateTicket(issueTicket));

            assertThat(Set.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(1L, 2L);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void concurrentFinalizersCommitExactlyOneVisitFinalization() throws Exception {
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            executeFixture(statement, "/db/outpatient_finalization_race_seed.sql");
        }

        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(ClinicalSchemaMigrationTest::tryFinalizeVisit);
            var second = executor.submit(ClinicalSchemaMigrationTest::tryFinalizeVisit);

            assertThat(Set.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        } finally {
            executor.shutdownNow();
        }
    }

    private static boolean tryFinalizeVisit() throws SQLException {
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    INSERT INTO outpatient_finalizations (
                        visit_id, closing_encounter_id, conclusion_encounter_id,
                        finalized_by_user_id, finalized_by_doctor_id, request_id, review_token,
                        conclusion, evidence
                    ) VALUES (
                        '00000000-0000-0000-0000-000000000161',
                        '00000000-0000-0000-0000-000000000162',
                        '00000000-0000-0000-0000-000000000162',
                        '00000000-0000-0000-0000-000000000163',
                        (SELECT doctor_id FROM medical_encounters
                         WHERE id = '00000000-0000-0000-0000-000000000162'),
                        gen_random_uuid(), repeat('a', 64), 'Independent race conclusion', '{}'::jsonb
                    )
                    """);
            return true;
        } catch (SQLException failure) {
            assertThat(failure.getSQLState()).isEqualTo("23514");
            assertThat(failure.getMessage()).contains("clinically finalized");
            return false;
        }
    }

    private static long allocateTicket(String sql) throws SQLException {
        try (Connection connection = connect();
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery(sql)) {
            assertThat(result.next()).isTrue();
            return result.getLong(1);
        }
    }

    private static void executeFixture(
            Statement statement,
            String resource
    ) throws Exception {
        try (var stream = Objects.requireNonNull(
                ClinicalSchemaMigrationTest.class.getResourceAsStream(resource)
        )) {
            statement.execute(
                    new String(stream.readAllBytes(),
                            StandardCharsets.UTF_8)
            );
        }
    }

    private static Connection connect() throws SQLException {
        String url = requiredEnvironment("CLINICAL_TEST_JDBC_URL");
        if (!url.matches("jdbc:postgresql://[^/]+/clinical_schema_test(?:\\?.*)?")) {
            throw new IllegalArgumentException(
                    "Test URL must target the dedicated clinical_schema_test database"
            );
        }
        return DriverManager.getConnection(
                url,
                requiredEnvironment("CLINICAL_TEST_DB_USER"),
                requiredEnvironment("CLINICAL_TEST_DB_PASSWORD")
        );
    }

    private static String requiredEnvironment(String name) {
        return Objects.requireNonNull(System.getenv(name), name + " must be set");
    }

    private static Set<String> strings(Statement statement, String sql) throws SQLException {
        Set<String> values = new HashSet<>();
        try (ResultSet result = statement.executeQuery(sql)) {
            while (result.next()) {
                values.add(result.getString(1));
            }
        }
        return values;
    }
}
