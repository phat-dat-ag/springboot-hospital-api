package com.hospitalmanagement.hospital.outpatient;

import com.hospitalmanagement.hospital.outpatient.IntakeDtos.Payment;
import com.hospitalmanagement.hospital.outpatient.IntakeDtos.PaymentCategory;
import com.hospitalmanagement.hospital.outpatient.IntakeDtos.PaymentMethod;
import com.hospitalmanagement.hospital.outpatient.IntakeDtos.Quote;
import com.hospitalmanagement.hospital.outpatient.IntakeDtos.Room;
import com.hospitalmanagement.hospital.outpatient.IntakeDtos.VisitRoom;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class IntakeStore {
    private final JdbcClient jdbc;

    void lockRequest(String scope, String key) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext(:scope), hashtext(:key))")
                .param("scope", scope)
                .param("key", key)
                .query((row, index) -> true)
                .single();
    }

    boolean isCashier(UUID actor, boolean lock) {
        String lockingClause = lock ? " FOR SHARE" : "";

        return jdbc.sql("""
                        SELECT id FROM outpatient_cashier_assignments
                        WHERE staff_user_id = :actor AND ended_at IS NULL
                        """ + lockingClause)
                .param("actor", actor)
                .query(UUID.class)
                .optional()
                .isPresent();
    }

    List<Room> listRooms(UUID after, int limit) {
        return jdbc.sql("""
                        SELECT id, code, name FROM outpatient_rooms
                        WHERE is_active AND (CAST(:after AS uuid) IS NULL OR id > :after)
                        ORDER BY id LIMIT :limit
                        """)
                .param("after", after)
                .param("limit", limit)
                .query((row, index) -> room(row))
                .list();
    }

    boolean areRoomsAvailable(List<UUID> roomIds) {
        return jdbc.sql("""
                        SELECT id FROM outpatient_rooms WHERE id IN (:rooms) AND is_active
                        ORDER BY id FOR SHARE
                        """)
                .param("rooms", roomIds)
                .query(UUID.class)
                .list()
                .size() == roomIds.size();
    }

    Optional<VisitState> findVisit(UUID id, boolean lock) {
        String lockingClause = lock ? " FOR UPDATE OF v" : "";

        return jdbc.sql("""
                        SELECT v.id, v.patient_id, v.payment_category, v.registration_date,
                               v.registered_by_user_id, t.id AS ticket_id
                        FROM outpatient_visits v
                        JOIN outpatient_tickets t ON t.visit_id = v.id AND t.encounter_id IS NULL
                           AND t.status <> 'cancelled'
                        JOIN patients p ON p.id = v.patient_id AND p.deleted_at IS NULL
                        WHERE v.id = :id AND v.payment_category IS NOT NULL
                        """ + lockingClause)
                .param("id", id)
                .query((row, index) -> new VisitState(
                        id,
                        row.getObject("patient_id", UUID.class),
                        PaymentCategory.valueOf(
                                row.getString("payment_category").toUpperCase(Locale.ROOT)
                        ),
                        row.getObject("registration_date", LocalDate.class),
                        row.getObject("registered_by_user_id", UUID.class),
                        row.getObject("ticket_id", UUID.class)
                ))
                .optional();
    }

    List<VisitRoom> findRooms(UUID visitId) {
        return jdbc.sql("""
                        SELECT e.id AS encounter_id, r.id, r.code, r.name, e.examination_price_vnd,
                               t.id AS ticket_id, t.ticket_number, t.status, c.clinic_date
                        FROM medical_encounters e
                        JOIN outpatient_rooms r ON r.id = e.room_id
                        LEFT JOIN outpatient_tickets t ON t.encounter_id = e.id
                        LEFT JOIN outpatient_queue_counters c ON c.id = t.counter_id
                        WHERE e.visit_id = :visit ORDER BY r.id
                        """)
                .param("visit", visitId)
                .query((row, index) -> new VisitRoom(
                        row.getObject("encounter_id", UUID.class),
                        room(row),
                        row.getLong("examination_price_vnd"),
                        row.getObject("ticket_id", UUID.class),
                        row.getObject("ticket_number", Long.class),
                        row.getObject("clinic_date", LocalDate.class),
                        row.getString("status")
                ))
                .list();
    }

    void insertVisit(VisitState visit) {
        jdbc.sql("""
                        INSERT INTO outpatient_visits(
                            id, patient_id, payment_category, registration_date,
                            registered_by_user_id
                        )
                        VALUES (:visit, :patient, :category, :date, :actor)
                        """)
                .param("visit", visit.id())
                .param("patient", visit.patientId())
                .param("category", visit.category().databaseValue())
                .param("date", visit.date())
                .param("actor", visit.registrar())
                .update();
    }

    void insertRoom(
            VisitState visit,
            UUID room,
            Quote quote,
            OffsetDateTime scheduledAt
    ) {
        UUID encounter = UUID.randomUUID();

        jdbc.sql("""
                        INSERT INTO medical_encounters(
                            id, encounter_number, visit_id, patient_id, room_id, payment_category,
                            examination_rate_id, examination_price_vnd, scheduled_at
                        )
                        VALUES (:id, :number, :visit, :patient, :room, :category,
                                :rate, :price, :scheduledAt)
                        """)
                .param("id", encounter)
                .param("number", "OP-" + encounter.toString().replace("-", ""))
                .param("visit", visit.id())
                .param("patient", visit.patientId())
                .param("room", room)
                .param("category", visit.category().databaseValue())
                .param("rate", quote.rateId())
                .param("price", quote.unitPriceVnd())
                .param("scheduledAt", scheduledAt)
                .update();

        jdbc.sql("""
                        INSERT INTO encounter_status_histories(
                            encounter_id, to_status, actor_user_id, reason
                        )
                        VALUES (:encounter, 'scheduled', :actor, 'outpatient_intake')
                        """)
                .param("encounter", encounter)
                .param("actor", visit.registrar())
                .update();
    }

    void applyQuote(UUID visit, Quote quote, LocalDate date) {
        jdbc.sql("""
                        UPDATE medical_encounters
                        SET examination_rate_id = :rate, examination_price_vnd = :price,
                            examination_priced_on = :date
                        WHERE visit_id = :visit AND room_id IS NOT NULL
                        """)
                .param("visit", visit)
                .param("rate", quote.rateId())
                .param("price", quote.unitPriceVnd())
                .param("date", date)
                .update();
    }

    Optional<PostedPayment> findPayment(UUID visit) {
        return jdbc.sql("""
                        SELECT id, amount_vnd, posted_at, examination_payment_method,
                               examination_quote_token
                        FROM outpatient_money_movements
                        WHERE visit_id = :visit AND kind = 'examination_payment'
                        ORDER BY posted_at, id LIMIT 1
                        """)
                .param("visit", visit)
                .query((row, index) -> payment(row))
                .optional();
    }

    Optional<UUID> findRequestMovement(UUID actor, String key) {
        return jdbc.sql("""
                        SELECT id FROM outpatient_money_movements
                        WHERE actor_user_id = :actor AND request_key = :key
                        """)
                .param("actor", actor)
                .param("key", key)
                .query(UUID.class)
                .optional();
    }

    void postPayment(
            UUID id,
            UUID visit,
            UUID actor,
            String key,
            Quote quote,
            PaymentMethod method
    ) {
        jdbc.sql("""
                        INSERT INTO outpatient_money_movements (
                            id, visit_id, kind, amount_vnd, actor_user_id, request_key,
                            examination_quote_token, examination_payment_method
                        )
                        VALUES (:id, :visit, 'examination_payment', :amount, :actor, :key,
                                :token, :method)
                        """)
                .param("id", id)
                .param("visit", visit)
                .param("amount", quote.amountVnd())
                .param("actor", actor)
                .param("key", key)
                .param("token", quote.token())
                .param("method", method.databaseValue())
                .update();

        jdbc.sql("""
                        INSERT INTO outpatient_examination_payment_items(
                            encounter_id, visit_id, movement_id
                        )
                        SELECT id, visit_id, :movement FROM medical_encounters
                        WHERE visit_id = :visit AND room_id IS NOT NULL
                        """)
                .param("movement", id)
                .param("visit", visit)
                .update();
    }

    void issueRoomTicket(UUID visit, VisitRoom room, LocalDate date, UUID actor) {
        jdbc.sql("""
                        SELECT id FROM issue_outpatient_ticket(
                            :ticket, :date, NULL, :visit, :encounter, :room, :actor
                        )
                        """)
                .param("ticket", UUID.randomUUID())
                .param("date", date)
                .param("visit", visit)
                .param("encounter", room.encounterId())
                .param("room", room.room().id())
                .param("actor", actor)
                .query(UUID.class)
                .single();
    }

    void audit(UUID actor, UUID patient, String entityType, UUID entityId, String reason) {
        audit(actor, patient, entityType, entityId, reason, "create");
    }

    void auditUpdate(UUID actor, UUID patient, String entityType, UUID entityId, String reason) {
        audit(actor, patient, entityType, entityId, reason, "update");
    }

    private void audit(
            UUID actor,
            UUID patient,
            String entityType,
            UUID entityId,
            String reason,
            String operation
    ) {
        jdbc.sql("""
                        INSERT INTO clinical_audit_logs (
                            patient_id, actor_user_id, actor_type, operation, entity_type,
                            entity_id, reason_code
                        )
                        VALUES (:patient, :actor, 'user', :operation, :entity, :id, :reason)
                        """)
                .param("patient", patient)
                .param("actor", actor)
                .param("operation", operation)
                .param("entity", entityType)
                .param("id", entityId)
                .param("reason", reason)
                .update();
    }

    private static Room room(ResultSet row) throws SQLException {
        return new Room(
                row.getObject("id", UUID.class),
                row.getString("code"),
                row.getString("name")
        );
    }

    private static PostedPayment payment(ResultSet row) throws SQLException {
        String method = row.getString("examination_payment_method");

        Payment payment = new Payment(
                row.getObject("id", UUID.class),
                row.getLong("amount_vnd"),
                method == null
                        ? null
                        : PaymentMethod.valueOf(method.toUpperCase(Locale.ROOT)),
                row.getObject("posted_at", OffsetDateTime.class).toInstant()
        );

        return new PostedPayment(
                payment,
                row.getString("examination_quote_token")
        );
    }

    record VisitState(
            UUID id,
            UUID patientId,
            PaymentCategory category,
            LocalDate date,
            UUID registrar,
            UUID ticketId
    ) {
    }

    record PostedPayment(
            Payment payment,
            String quoteToken
    ) {
    }
}
