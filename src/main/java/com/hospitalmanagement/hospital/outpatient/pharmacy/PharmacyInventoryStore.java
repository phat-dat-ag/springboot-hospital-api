package com.hospitalmanagement.hospital.outpatient.pharmacy;

import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.ProductPrice;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.StockReceipt;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class PharmacyInventoryStore {
    private final JdbcClient jdbcClient;

    public boolean activeMedication(UUID medication) {
        return jdbcClient.sql("""
                        SELECT m.id FROM medications m
                        JOIN medication_categories c ON c.id = m.category_id
                        WHERE m.id = :id AND m.deleted_at IS NULL AND c.deleted_at IS NULL
                        FOR SHARE OF m, c
                        """)
                .param("id", medication)
                .query(UUID.class)
                .optional()
                .isPresent();
    }

    public List<ProductPrice> prices(List<UUID> medications, boolean lock) {
        if (medications.isEmpty()) {
            return List.of();
        }

        String lockingClause = lock ? " FOR UPDATE OF p FOR SHARE OF m, c" : "";

        return jdbcClient.sql("""
                        SELECT p.medication_id, p.stock_unit, p.unit_price_vnd, p.price_revision
                        FROM pharmacy_products p
                        JOIN medications m ON m.id = p.medication_id
                        JOIN medication_categories c ON c.id = m.category_id
                        WHERE p.medication_id IN (:ids) AND m.deleted_at IS NULL AND c.deleted_at IS NULL
                        ORDER BY p.medication_id
                        """ + lockingClause)
                .param("ids", medications)
                .query(ProductPrice.class)
                .list();
    }

    public List<StockLot> eligibleLots(List<UUID> medications, LocalDate date) {
        if (medications.isEmpty()) {
            return List.of();
        }

        return jdbcClient.sql("""
                        SELECT id, medication_id, lot_number, expires_on, on_hand
                        FROM pharmacy_stock_lots
                        WHERE medication_id IN (:ids) AND expires_on >= :date AND on_hand > 0
                        ORDER BY medication_id, expires_on, id
                        """)
                .param("ids", medications)
                .param("date", date)
                .query(StockLot.class)
                .list();
    }

    public Optional<ProductPrice> configure(
            UUID medication,
            String unit,
            long price,
            UUID actor
    ) {
        return jdbcClient.sql("""
                        INSERT INTO pharmacy_products(
                            medication_id, stock_unit, unit_price_vnd, updated_by_user_id
                        ) VALUES (:medication, :unit, :price, :actor)
                        ON CONFLICT (medication_id) DO UPDATE
                        SET unit_price_vnd = EXCLUDED.unit_price_vnd,
                            updated_by_user_id = EXCLUDED.updated_by_user_id
                        WHERE pharmacy_products.stock_unit = EXCLUDED.stock_unit
                        RETURNING medication_id, stock_unit, unit_price_vnd, price_revision
                        """)
                .param("medication", medication)
                .param("unit", unit)
                .param("price", price)
                .param("actor", actor)
                .query(ProductPrice.class)
                .optional();
    }

    public StockLot stockLot(
            UUID medication,
            String number,
            LocalDate expiresOn
    ) {
        jdbcClient.sql("""
                        INSERT INTO pharmacy_stock_lots(medication_id, lot_number, expires_on)
                        VALUES (:medication, :number, :expires)
                        ON CONFLICT (medication_id, lot_number) DO NOTHING
                        """)
                .param("medication", medication)
                .param("number", number)
                .param("expires", expiresOn)
                .update();

        return jdbcClient.sql("""
                        SELECT id, medication_id, lot_number, expires_on, on_hand FROM pharmacy_stock_lots
                        WHERE medication_id = :medication AND lot_number = :number
                        """)
                .param("medication", medication)
                .param("number", number)
                .query(StockLot.class)
                .single();
    }

    public void receive(
            StockLot lot,
            UUID actor,
            UUID request,
            BigDecimal quantity
    ) {
        jdbcClient.sql("""
                        INSERT INTO pharmacy_stock_movements(
                            lot_id, medication_id, receipt_request_id, quantity_delta, actor_user_id
                        ) VALUES (:lot, :medication, :request, :quantity, :actor)
                        """)
                .param("lot", lot.id())
                .param("medication", lot.medicationId())
                .param("request", request)
                .param("quantity", quantity)
                .param("actor", actor)
                .update();
    }

    public Optional<StockReceipt> receipt(UUID actor, UUID request) {
        return jdbcClient.sql("""
                        SELECT m.id, m.medication_id, m.lot_id, l.lot_number, l.expires_on,
                               m.quantity_delta, m.posted_at
                        FROM pharmacy_stock_movements m JOIN pharmacy_stock_lots l ON l.id = m.lot_id
                        WHERE m.actor_user_id = :actor AND m.receipt_request_id = :request
                        """)
                .param("actor", actor)
                .param("request", request)
                .query((row, index) -> new StockReceipt(
                        row.getObject("id", UUID.class),
                        row.getObject("medication_id", UUID.class),
                        row.getObject("lot_id", UUID.class),
                        row.getString("lot_number"),
                        row.getObject("expires_on", LocalDate.class),
                        row.getBigDecimal("quantity_delta"),
                        actor,
                        row.getObject("posted_at", OffsetDateTime.class).toInstant()
                ))
                .optional();
    }

    public void dispense(
            UUID sale,
            UUID item,
            StockLot lot,
            BigDecimal quantity,
            UUID actor
    ) {
        jdbcClient.sql("""
                        INSERT INTO pharmacy_stock_movements(lot_id, medication_id, sale_id,
                            prescription_item_id, quantity_delta, actor_user_id)
                        VALUES (:lot, :medication, :sale, :item, :quantity, :actor)
                        """)
                .param("lot", lot.id())
                .param("medication", lot.medicationId())
                .param("sale", sale)
                .param("item", item)
                .param("quantity", quantity.negate())
                .param("actor", actor)
                .update();
    }

    public record StockLot(
            UUID id,

            UUID medicationId,

            String lotNumber,

            LocalDate expiresOn,

            BigDecimal onHand
    ) {
    }
}
