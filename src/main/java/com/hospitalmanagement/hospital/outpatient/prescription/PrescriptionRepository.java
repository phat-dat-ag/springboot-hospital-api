package com.hospitalmanagement.hospital.outpatient.prescription;

import com.hospitalmanagement.hospital.outpatient.prescription.PrescriptionDtos.Item;
import com.hospitalmanagement.hospital.outpatient.prescription.PrescriptionDtos.ItemInput;
import com.hospitalmanagement.hospital.outpatient.prescription.PrescriptionDtos.Medication;
import com.hospitalmanagement.hospital.outpatient.prescription.PrescriptionDtos.Prescription;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
class PrescriptionRepository {
    private static final String HEADER = """
            SELECT id, prescription_number, encounter_id, prescribing_doctor_id, status,
                   draft_revision, signed_by_user_id, signed_at, supersedes_prescription_id,
                   reason, creation_digest
            FROM prescriptions WHERE encounter_id = :encounter
            """;

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    public List<Medication> catalog(String query, UUID after, int size) {
        return jdbcClient.sql("""
                        SELECT m.id, m.code, m.generic_name, m.brand_name, m.dosage_form, m.strength
                        FROM medications m JOIN medication_categories c ON c.id = m.category_id
                        WHERE m.deleted_at IS NULL AND c.deleted_at IS NULL
                          AND (CAST(:after AS uuid) IS NULL OR m.id > :after)
                          AND (strpos(lower(m.generic_name), lower(:query)) > 0
                               OR strpos(lower(m.code), lower(:query)) > 0)
                        ORDER BY m.id LIMIT :size
                        """)
                .param("query", query).param("after", after).param("size", size)
                .query((row, index) -> medication(row)).list();
    }

    public Optional<Medication> medication(UUID id) {
        return jdbcClient.sql("""
                        SELECT m.id, m.code, m.generic_name, m.brand_name, m.dosage_form, m.strength
                        FROM medications m JOIN medication_categories c ON c.id = m.category_id
                        WHERE m.id = :id AND m.deleted_at IS NULL AND c.deleted_at IS NULL
                        FOR SHARE OF m, c
                        """)
                .param("id", id).query((row, index) -> medication(row)).optional();
    }

    public Optional<Header> find(UUID encounter, UUID id) {
        return jdbcClient.sql(HEADER + " AND id = :id")
                .param("encounter", encounter).param("id", id)
                .query((row, index) -> header(row)).optional();
    }

    public List<Header> list(UUID encounter, UUID after, int size) {
        return jdbcClient.sql(HEADER + """
                        AND (CAST(:after AS uuid) IS NULL OR id > :after)
                        ORDER BY id LIMIT :size
                        """)
                .param("encounter", encounter)
                .param("after", after).param("size", size)
                .query((row, index) -> header(row)).list();
    }

    public Prescription details(Header header) {
        List<Item> items = jdbcClient.sql("""
                        SELECT id, item_number, medication_snapshot, dosage, administration_route,
                               frequency, duration_days, starts_on, ends_on, quantity,
                               quantity_unit, instructions, as_needed
                        FROM prescription_items WHERE prescription_id = :id ORDER BY item_number
                        """)
                .param("id", header.id())
                .query((row, index) -> new Item(
                        row.getObject("id", UUID.class), row.getInt("item_number"),
                        readMedicationSnapshot(row.getString("medication_snapshot")),
                        row.getString("dosage"), row.getString("administration_route"),
                        row.getString("frequency"), row.getObject("duration_days", Integer.class),
                        row.getObject("starts_on", LocalDate.class),
                        row.getObject("ends_on", LocalDate.class), row.getBigDecimal("quantity"),
                        row.getString("quantity_unit"), row.getString("instructions"),
                        row.getBoolean("as_needed")
                ))
                .list();

        return new Prescription(
                header.id(),
                header.number(),
                header.encounter(),
                header.doctor(),
                header.status(),
                header.revision(),
                header.signedBy(),
                header.signedAt(),
                header.supersedes(),
                header.reason(),
                items
        );
    }

    private Medication readMedicationSnapshot(String snapshot) {
        return snapshot == null ? null : objectMapper.readValue(snapshot, Medication.class);
    }

    public boolean insert(
            UUID id, UUID encounter, UUID doctor, String digest, UUID supersedes, String reason
    ) {
        return jdbcClient.sql("""
                        INSERT INTO prescriptions (
                            id, prescription_number, encounter_id, prescribing_doctor_id,
                            creation_digest, supersedes_prescription_id, reason
                        )
                        VALUES (:id, :number, :encounter, :doctor, :digest, :supersedes, :reason)
                        ON CONFLICT (id) DO NOTHING
                        """)
                .param("id", id).param("number", "RX-" + id.toString().replace("-", ""))
                .param("encounter", encounter).param("doctor", doctor).param("digest", digest)
                .param("supersedes", supersedes).param("reason", reason).update() == 1;
    }

    public void replaceItems(UUID id) {
        jdbcClient.sql("DELETE FROM prescription_items WHERE prescription_id = :id")
                .param("id", id).update();
        jdbcClient.sql("UPDATE prescriptions SET draft_revision = draft_revision + 1 WHERE id = :id")
                .param("id", id).update();
    }

    public void insertItem(UUID id, int number, Medication medication, ItemInput item) {
        jdbcClient.sql("""
                        INSERT INTO prescription_items (
                            prescription_id, medication_id, item_number, medication_snapshot,
                            dosage, administration_route, frequency, duration_days, starts_on,
                            ends_on, quantity, quantity_unit, instructions, as_needed
                        )
                        VALUES (:id, :medication, :number, CAST(:snapshot AS jsonb), :dosage,
                                :route, :frequency, :days, :starts, :ends, :quantity, :unit,
                                :instructions, :asNeeded)
                        """)
                .param("id", id).param("medication", medication.id()).param("number", number)
                .param("snapshot", objectMapper.writeValueAsString(medication))
                .param("dosage", item.dosage()).param("route", item.administrationRoute())
                .param("frequency", item.frequency()).param("days", item.durationDays())
                .param("starts", item.startsOn()).param("ends", item.endsOn())
                .param("quantity", item.quantity()).param("unit", item.quantityUnit())
                .param("instructions", item.instructions())
                .param("asNeeded", Boolean.TRUE.equals(item.asNeeded())).update();
    }

    public void sign(UUID id, UUID actor) {
        jdbcClient.sql("""
                        UPDATE prescriptions SET status = 'signed', signed_by_user_id = :actor,
                               signed_at = clock_timestamp() WHERE id = :id
                        """)
                .param("id", id).param("actor", actor).update();
    }

    public void changeStatus(UUID id, String status, String reason) {
        jdbcClient.sql("UPDATE prescriptions SET status = :status, reason = :reason WHERE id = :id")
                .param("id", id).param("status", status).param("reason", reason).update();
    }

    public void history(UUID id, String previous, String status, UUID actor, String reason) {
        jdbcClient.sql("""
                        INSERT INTO prescription_histories (
                            prescription_id, from_status, to_status, actor_user_id, reason
                        ) VALUES (:id, :previous, :status, :actor, :reason)
                        """)
                .param("id", id).param("previous", previous).param("status", status)
                .param("actor", actor).param("reason", reason).update();
    }

    private static Medication medication(ResultSet row) throws SQLException {
        return new Medication(
                row.getObject("id", UUID.class), row.getString("code"),
                row.getString("generic_name"), row.getString("brand_name"),
                row.getString("dosage_form"), row.getString("strength")
        );
    }

    private static Header header(ResultSet row) throws SQLException {
        OffsetDateTime signedAt = row.getObject("signed_at", OffsetDateTime.class);
        return new Header(
                row.getObject("id", UUID.class), row.getString("prescription_number"),
                row.getObject("encounter_id", UUID.class),
                row.getObject("prescribing_doctor_id", UUID.class), row.getString("status"),
                row.getInt("draft_revision"), row.getObject("signed_by_user_id", UUID.class),
                signedAt == null ? null : signedAt.toInstant(),
                row.getObject("supersedes_prescription_id", UUID.class), row.getString("reason"),
                row.getString("creation_digest")
        );
    }

    public record Header(
            UUID id,

            String number,

            UUID encounter,

            UUID doctor,

            String status,

            int revision,

            UUID signedBy,

            Instant signedAt,

            UUID supersedes,

            String reason,

            String digest
    ) {
    }
}
