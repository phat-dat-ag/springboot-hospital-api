package com.hospitalmanagement.hospital.outpatient;

import com.hospitalmanagement.hospital.outpatient.IntakeDtos.ReceptionQueue;
import com.hospitalmanagement.hospital.outpatient.IntakeDtos.Ticket;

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
public class ReceptionQueueStore {
    private static final String TICKET_QUERY = """
            SELECT t.id, c.reception_queue, c.clinic_date, t.ticket_number, t.status, t.changed_at,
                   t.visit_id, t.changed_by_user_id, t.reason
            FROM outpatient_tickets t
            JOIN outpatient_queue_counters c ON c.id = t.counter_id
            WHERE t.encounter_id IS NULL
            """;

    private final JdbcClient jdbc;

    Optional<TicketState> find(UUID id, boolean lock) {
        String lockingClause = lock ? " FOR UPDATE OF t" : "";

        return jdbc.sql(TICKET_QUERY + " AND t.id = :id" + lockingClause)
                .param("id", id)
                .query((row, index) -> state(row))
                .optional();
    }

    boolean wasIssuedBy(UUID id, UUID actor) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM outpatient_ticket_events
                            WHERE ticket_id = :id AND status = 'waiting' AND actor_user_id = :actor
                        )
                        """)
                .param("id", id)
                .param("actor", actor)
                .query(Boolean.class)
                .single();
    }

    void issue(UUID id, ReceptionQueue queue, LocalDate date, UUID actor) {
        jdbc.sql("""
                        SELECT id FROM issue_outpatient_ticket(
                            :id, :date, :queue, NULL, NULL, NULL, :actor
                        )
                        """)
                .param("id", id)
                .param("date", date)
                .param("queue", queue.databaseValue())
                .param("actor", actor)
                .query(UUID.class)
                .single();
    }

    List<Ticket> list(ReceptionQueue queue, LocalDate date, long after, int limit) {
        return jdbc.sql(TICKET_QUERY + """
                        AND c.reception_queue = :queue AND c.clinic_date = :date
                        AND t.status IN ('waiting', 'serving', 'missed')
                        AND t.ticket_number > :after
                        ORDER BY t.ticket_number LIMIT :limit
                        """)
                .param("queue", queue.databaseValue())
                .param("date", date)
                .param("after", after)
                .param("limit", limit)
                .query((row, index) -> state(row).ticket())
                .list();
    }

    Optional<Call> findCall(UUID requestId) {
        return jdbc.sql("""
                        SELECT ticket_id, actor_user_id FROM outpatient_reception_calls
                        WHERE request_id = :id
                        """)
                .param("id", requestId)
                .query((row, index) -> new Call(
                        row.getObject("ticket_id", UUID.class),
                        row.getObject("actor_user_id", UUID.class)
                ))
                .optional();
    }

    Optional<UUID> lockNext(ReceptionQueue queue, LocalDate date) {
        return jdbc.sql("""
                        SELECT t.id FROM outpatient_tickets t
                        JOIN outpatient_queue_counters c ON c.id = t.counter_id
                        WHERE c.reception_queue = :queue AND c.clinic_date = :date
                            AND t.status = 'waiting'
                        ORDER BY t.ticket_number LIMIT 1 FOR UPDATE OF t
                        """)
                .param("queue", queue.databaseValue())
                .param("date", date)
                .query(UUID.class)
                .optional();
    }

    void recordCall(UUID requestId, UUID ticketId, UUID actor) {
        transition(ticketId, "serving", actor, null);

        jdbc.sql("""
                        INSERT INTO outpatient_reception_calls(request_id, ticket_id, actor_user_id)
                        VALUES (:request, :ticket, :actor)
                        """)
                .param("request", requestId)
                .param("ticket", ticketId)
                .param("actor", actor)
                .update();
    }

    boolean isServing(UUID actor) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM outpatient_tickets
                            WHERE room_id IS NULL AND status = 'serving'
                                AND changed_by_user_id = :actor
                        )
                        """)
                .param("actor", actor)
                .query(Boolean.class)
                .single();
    }

    void transition(UUID id, String status, UUID actor, String reason) {
        jdbc.sql("""
                        UPDATE outpatient_tickets
                        SET status = :status, changed_by_user_id = :actor, reason = :reason
                        WHERE id = :id
                        """)
                .param("status", status)
                .param("actor", actor)
                .param("reason", reason)
                .param("id", id)
                .update();
    }

    void linkVisit(UUID id, UUID visitId, UUID actor) {
        jdbc.sql("""
                        UPDATE outpatient_tickets
                        SET visit_id = :visit, changed_by_user_id = :actor,
                            reason = 'intake_registered'
                        WHERE id = :id
                        """)
                .param("visit", visitId)
                .param("actor", actor)
                .param("id", id)
                .update();
    }

    private static TicketState state(ResultSet row) throws SQLException {
        Ticket ticket = new Ticket(
                row.getObject("id", UUID.class),
                ReceptionQueue.valueOf(row.getString("reception_queue").toUpperCase(Locale.ROOT)),
                row.getObject("clinic_date", LocalDate.class),
                row.getLong("ticket_number"),
                row.getString("status"),
                row.getObject("changed_at", OffsetDateTime.class).toInstant()
        );

        return new TicketState(
                ticket,
                row.getObject("visit_id", UUID.class),
                row.getObject("changed_by_user_id", UUID.class),
                row.getString("reason")
        );
    }

    record TicketState(
            Ticket ticket,
            UUID visitId,
            UUID changedBy,
            String reason
    ) {
    }

    record Call(
            UUID ticketId,
            UUID actor
    ) {
    }
}
