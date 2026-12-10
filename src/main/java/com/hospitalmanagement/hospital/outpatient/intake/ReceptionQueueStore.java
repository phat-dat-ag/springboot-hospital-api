package com.hospitalmanagement.hospital.outpatient.intake;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.outpatient.OutpatientTicketRepository;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.ReceptionQueue;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.Ticket;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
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
            SELECT t.id, c.reception_queue, c.clinic_date, t.status, t.changed_at,
                   coalesce(t.reception_display_number, t.ticket_number) AS display_number,
                   t.visit_id, t.changed_by_user_id, t.reason
            FROM outpatient_tickets t
            JOIN outpatient_queue_counters c ON c.id = t.counter_id
            WHERE t.encounter_id IS NULL
            """;

    private final JdbcClient jdbc;
    private final OutpatientTicketRepository outpatientTicketRepository;

    public Optional<TicketState> find(UUID id, boolean lock) {
        String lockingClause = lock ? " FOR UPDATE OF t" : "";

        return jdbc.sql(TICKET_QUERY + " AND t.id = :id" + lockingClause)
                .param("id", id)
                .query((row, index) -> state(row))
                .optional();
    }

    public boolean wasIssuedBy(UUID id, UUID actor) {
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

    public void issue(UUID id, ReceptionQueue queue, LocalDate date, UUID actor) {
        try {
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
        } catch (DataAccessException failure) {
            if (failure.getMostSpecificCause() instanceof SQLException sql
                    && "P0422".equals(sql.getSQLState())
            ) {
                throw new BusinessException(ErrorCode.OUTPATIENT_RECEPTION_CAPACITY);
            }

            throw failure;
        }
    }

    public List<Ticket> list(ReceptionQueue queue, LocalDate date, long after, int limit) {
        return jdbc.sql(TICKET_QUERY + """
                        AND c.reception_queue = :queue AND c.clinic_date = :date
                        AND t.status IN ('waiting', 'serving', 'missed')
                        AND t.ticket_number > coalesce((
                            SELECT cursor_ticket.ticket_number
                            FROM outpatient_tickets cursor_ticket
                            WHERE cursor_ticket.counter_id = t.counter_id
                              AND cursor_ticket.room_id IS NULL
                              AND coalesce(cursor_ticket.reception_display_number,
                                           cursor_ticket.ticket_number) = :after
                        ), :after)
                        ORDER BY t.ticket_number LIMIT :limit
                        """)
                .param("queue", queue.databaseValue())
                .param("date", date)
                .param("after", after)
                .param("limit", limit)
                .query((row, index) -> state(row).ticket())
                .list();
    }

    public Optional<Call> findCall(UUID requestId) {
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

    public Optional<UUID> lockNext(ReceptionQueue queue, LocalDate date) {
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

    public void recordCall(UUID requestId, UUID ticketId, UUID actor) {
        outpatientTicketRepository.transition(ticketId, "serving", actor, null);

        jdbc.sql("""
                        INSERT INTO outpatient_reception_calls(request_id, ticket_id, actor_user_id)
                        VALUES (:request, :ticket, :actor)
                        """)
                .param("request", requestId)
                .param("ticket", ticketId)
                .param("actor", actor)
                .update();
    }

    public boolean isServing(UUID actor) {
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

    public void linkVisit(UUID id, UUID visitId, UUID actor) {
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
                row.getLong("display_number"),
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

    public record TicketState(
            Ticket ticket,
            UUID visitId,
            UUID changedBy,
            String reason
    ) {
    }

    public record Call(
            UUID ticketId,
            UUID actor
    ) {
    }
}
