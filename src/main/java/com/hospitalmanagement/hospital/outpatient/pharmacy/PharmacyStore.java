package com.hospitalmanagement.hospital.outpatient.pharmacy;

import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.PrescribedLine;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.PricedLine;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.SaleReceipt;
import com.hospitalmanagement.hospital.outpatient.prescription.PrescriptionDtos.Medication;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class PharmacyStore {
    private static final String PRESCRIPTIONS = """
            SELECT p.id, p.prescription_number, p.status, p.signed_at, e.id AS encounter_id,
                   r.id AS room_id, r.code AS room_code, r.name AS room_name,
                   sale.id AS sale_id, sale.completed_at
            FROM prescriptions p JOIN medical_encounters e ON e.id = p.encounter_id
            JOIN outpatient_rooms r ON r.id = e.room_id
            LEFT JOIN pharmacy_sales sale ON sale.prescription_id = p.id
            WHERE e.visit_id = :visit
            """;

    private static final String LINE_COLUMNS = """
            i.id, i.prescription_id, i.item_number, i.quantity, btrim(i.quantity_unit) AS quantity_unit,
            i.medication_snapshot, m.id AS medication_id, m.code, m.generic_name,
            m.brand_name, m.dosage_form, m.strength
            """;

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    public boolean isAssigned(UUID staff, boolean lock) {
        String lockingClause = lock ? " FOR SHARE" : "";

        return jdbcClient.sql("""
                        SELECT id FROM pharmacy_staff_assignments
                        WHERE staff_user_id = :staff AND ended_at IS NULL
                        """ + lockingClause)
                .param("staff", staff)
                .query(UUID.class)
                .optional()
                .isPresent();
    }

    public boolean isSettled(UUID visit) {
        return jdbcClient.sql("""
                        SELECT EXISTS (SELECT 1 FROM outpatient_settlements WHERE visit_id = :visit)
                        """)
                .param("visit", visit)
                .query(Boolean.class)
                .single();
    }

    public List<PrescriptionHeader> signedPrescriptions(UUID visit, UUID after, int limit) {
        return jdbcClient.sql(PRESCRIPTIONS + """
                        AND p.status = 'signed'
                        AND (CAST(:after AS uuid) IS NULL OR p.id > :after)
                        ORDER BY p.id LIMIT :limit
                        """)
                .param("visit", visit)
                .param("after", after)
                .param("limit", limit)
                .query((row, index) -> header(row))
                .list();
    }

    public Optional<PrescriptionHeader> prescription(UUID visit, UUID prescription, boolean lock) {
        String lockingClause = lock ? " FOR UPDATE OF p" : "";

        return jdbcClient.sql(PRESCRIPTIONS + " AND p.id = :prescription" + lockingClause)
                .param("visit", visit)
                .param("prescription", prescription)
                .query((row, index) -> header(row))
                .optional();
    }

    public Map<UUID, List<PrescribedLine>> prescribedItems(List<UUID> prescriptions) {
        if (prescriptions.isEmpty()) {
            return Map.of();
        }

        Map<UUID, List<PrescribedLine>> items = new HashMap<>();
        jdbcClient.sql("SELECT " + LINE_COLUMNS + """
                        FROM prescription_items i JOIN medications m ON m.id = i.medication_id
                        WHERE i.prescription_id IN (:prescriptions) ORDER BY i.item_number
                        """)
                .param("prescriptions", prescriptions)
                .query(row -> {
                    UUID prescription = row.getObject("prescription_id", UUID.class);
                    items.computeIfAbsent(prescription, id -> new ArrayList<>()).add(line(row));
                });

        return items;
    }

    public Optional<SaleRequest> saleRequest(UUID actor, UUID request) {
        return jdbcClient.sql("""
                        SELECT id, visit_id, prescription_id, review_token
                        FROM pharmacy_sales WHERE actor_user_id = :actor AND request_key = :key
                        """)
                .param("actor", actor)
                .param("key", requestKey(request))
                .query(SaleRequest.class)
                .optional();
    }

    public UUID openSale(
            UUID visit,
            PrescriptionHeader prescription,
            UUID actor,
            UUID request,
            String reviewToken,
            LocalDate date
    ) {
        return jdbcClient.sql("""
                        INSERT INTO pharmacy_sales(visit_id, prescription_id, encounter_id,
                            actor_user_id, request_key, review_token, dispensed_on)
                        VALUES (:visit, :prescription, :encounter, :actor, :key, :token, :date)
                        RETURNING id
                        """)
                .param("visit", visit)
                .param("prescription", prescription.id())
                .param("encounter", prescription.encounterId())
                .param("actor", actor)
                .param("key", requestKey(request))
                .param("token", reviewToken)
                .param("date", date)
                .query(UUID.class)
                .single();
    }

    public void recordLine(UUID sale, UUID prescription, PricedLine line) {
        jdbcClient.sql("""
                        INSERT INTO pharmacy_sale_items(sale_id, prescription_id,
                            prescription_item_id, quantity, unit_price_vnd)
                        VALUES (:sale, :prescription, :item, :quantity, :price)
                        """)
                .param("sale", sale)
                .param("prescription", prescription)
                .param("item", line.item().itemId())
                .param("quantity", line.item().quantity())
                .param("price", line.unitPriceVnd())
                .update();
    }

    public void postSale(UUID sale, long total) {
        jdbcClient.sql("""
                        UPDATE pharmacy_sales
                        SET completed_at = clock_timestamp(), paid_vnd = :total, payment_reference = :ref
                        WHERE id = :sale
                        """)
                .param("sale", sale)
                .param("total", total)
                .param("ref", "PHARMACY-" + sale)
                .update();
    }

    public SaleReceipt receipt(UUID sale) {
        List<PricedLine> items = jdbcClient.sql("SELECT " + LINE_COLUMNS + """
                        , sold.unit_price_vnd, sold.quantity * sold.unit_price_vnd AS line_total_vnd
                        FROM pharmacy_sale_items sold
                        JOIN prescription_items i ON i.id = sold.prescription_item_id
                        JOIN medications m ON m.id = i.medication_id
                        WHERE sold.sale_id = :sale ORDER BY i.item_number
                        """)
                .param("sale", sale)
                .query((row, index) -> new PricedLine(
                        line(row), row.getLong("unit_price_vnd"), row.getBigDecimal("line_total_vnd")
                ))
                .list();

        return jdbcClient.sql("""
                        SELECT s.*, p.prescription_number, r.id AS room_id, r.code AS room_code
                        FROM pharmacy_sales s JOIN prescriptions p ON p.id = s.prescription_id
                        JOIN medical_encounters e ON e.id = s.encounter_id
                        JOIN outpatient_rooms r ON r.id = e.room_id
                        WHERE s.id = :sale AND s.completed_at IS NOT NULL
                        """)
                .param("sale", sale)
                .query((row, index) -> new SaleReceipt(
                        sale,
                        row.getObject("visit_id", UUID.class),
                        row.getObject("prescription_id", UUID.class),
                        row.getString("prescription_number"),
                        row.getObject("encounter_id", UUID.class),
                        row.getObject("room_id", UUID.class),
                        row.getString("room_code"),
                        row.getObject("actor_user_id", UUID.class),
                        instant(row, "completed_at"),
                        row.getLong("paid_vnd"),
                        row.getString("payment_reference"),
                        items
                ))
                .single();
    }

    private PrescribedLine line(ResultSet row) throws SQLException {
        String snapshot = row.getString("medication_snapshot");
        Medication medication = snapshot == null
                ? new Medication(
                row.getObject("medication_id", UUID.class),
                row.getString("code"),
                row.getString("generic_name"),
                row.getString("brand_name"),
                row.getString("dosage_form"),
                row.getString("strength")
        )
                : objectMapper.readValue(snapshot, Medication.class);

        return new PrescribedLine(
                row.getObject("id", UUID.class),
                row.getInt("item_number"),
                medication,
                row.getBigDecimal("quantity"),
                row.getString("quantity_unit")
        );
    }

    private static PrescriptionHeader header(ResultSet row) throws SQLException {
        return new PrescriptionHeader(
                row.getObject("id", UUID.class),
                row.getString("prescription_number"),
                row.getString("status"),
                row.getObject("encounter_id", UUID.class),
                row.getObject("room_id", UUID.class),
                row.getString("room_code"),
                row.getString("room_name"),
                instant(row, "signed_at"),
                row.getObject("sale_id", UUID.class),
                instant(row, "completed_at")
        );
    }

    private static String requestKey(UUID request) {
        return "pharmacy-" + request;
    }

    private static Instant instant(ResultSet row, String field) throws SQLException {
        OffsetDateTime time = row.getObject(field, OffsetDateTime.class);

        return time == null ? null : time.toInstant();
    }

    public record PrescriptionHeader(
            UUID id,

            String number,

            String status,

            UUID encounterId,

            UUID roomId,

            String roomCode,

            String roomName,

            Instant signedAt,

            UUID saleId,

            Instant completedAt
    ) {
    }

    public record SaleRequest(
            UUID id,

            UUID visitId,

            UUID prescriptionId,

            String reviewToken
    ) {
    }
}
