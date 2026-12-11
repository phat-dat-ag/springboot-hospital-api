package com.hospitalmanagement.hospital.outpatient.room;

import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.Room;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareDtos.AwaitedResults;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareDtos.RoomProgress;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareDtos.RoomTicket;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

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
public class RoomCareStore {
    private static final String VERIFIED_RESULT = """
            (EXISTS (
                SELECT 1 FROM ancillary_result_revisions r WHERE r.order_id = o.id
            ) OR EXISTS (
                SELECT 1 FROM lab_orders lab
                JOIN lab_order_items item ON item.lab_order_id = lab.id
                JOIN lab_results result ON result.lab_order_item_id = item.id
                WHERE lab.ancillary_order_id = o.id AND result.status = 'verified'
            ))
            """;

    private static final String RESULT_READY = "o.status = 'completed' AND " + VERIFIED_RESULT;

    private static final String ACTIVE_OPERATOR_ASSIGNMENTS = """
            SELECT id FROM outpatient_room_operator_assignments
            WHERE staff_user_id = :actor AND ended_at IS NULL
            """;

    private static final String PAID_ROOMS = """
            SELECT e.id AS encounter_id, e.visit_id, e.patient_id, e.doctor_id,
                   e.status AS room_status, e.updated_at, e.started_at, e.resolved_at,
                   e.clinical_conclusion, e.resolved_by_user_id, e.resolution_reason,
                   e.departure_note, r.id AS room_id, r.code, r.name,
                   t.id AS ticket_id, t.ticket_number, t.changed_at, t.status AS ticket_status,
                   c.clinic_date, paused.order_ids, paused.pending_ids, paused.cancelled_ids,
                   concat_ws(' ', p.given_name, nullif(p.family_name, '')) AS patient_name
            FROM medical_encounters e
            JOIN outpatient_rooms r ON r.id = e.room_id
            JOIN outpatient_tickets t ON t.encounter_id = e.id
            JOIN outpatient_queue_counters c ON c.id = t.counter_id
            JOIN patients p ON p.id = e.patient_id AND p.deleted_at IS NULL
            JOIN outpatient_examination_payment_items item ON item.encounter_id = e.id
            JOIN active_outpatient_money_movements payment ON payment.id = item.movement_id
                AND payment.kind = 'examination_payment'
            LEFT JOIN LATERAL (
                SELECT array_agg(o.id ORDER BY o.id) AS order_ids,
                    array_agg(o.id ORDER BY o.id) FILTER (
                        WHERE o.status <> 'cancelled' AND NOT (%s)
                    ) AS pending_ids,
                    array_agg(o.id ORDER BY o.id) FILTER (
                        WHERE o.status = 'cancelled'
                    ) AS cancelled_ids
                FROM outpatient_room_awaited_orders awaited
                JOIN ancillary_orders o ON o.id = awaited.order_id
                WHERE awaited.pause_history_id = (
                    SELECT h.id FROM encounter_status_histories h
                    WHERE h.encounter_id = e.id AND h.to_status = 'paused'
                    ORDER BY h.occurred_at DESC, h.id DESC LIMIT 1
                )
            ) paused ON e.status = 'paused'
            WHERE true
            """.formatted(RESULT_READY);

    private static final String UNRESOLVED_WORK = """
             AND (o.status IN ('ordered', 'in_progress') OR (
                o.status = 'completed' AND NOT %s
             ))
             ORDER BY o.id LIMIT 50
            """.formatted(VERIFIED_RESULT);

    private final JdbcClient jdbcClient;

    public boolean isOperator(UUID room, UUID actor, boolean lock) {
        return jdbcClient.sql(ACTIVE_OPERATOR_ASSIGNMENTS
                        + "AND room_id = :room" + (lock ? " FOR SHARE" : ""))
                .param("room", room)
                .param("actor", actor)
                .query(UUID.class)
                .optional()
                .isPresent();
    }

    public boolean hasOperatorAssignment(UUID actor) {
        return jdbcClient.sql("SELECT EXISTS (" + ACTIVE_OPERATOR_ASSIGNMENTS + ")")
                .param("actor", actor)
                .query(Boolean.class)
                .single();
    }

    public boolean canReadAsOperator(UUID visit, UUID actor) {
        return jdbcClient.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM medical_encounters e
                            JOIN outpatient_room_operator_assignments a ON a.room_id = e.room_id
                            WHERE e.visit_id = :visit AND a.staff_user_id = :actor
                                AND a.ended_at IS NULL
                        )
                        """)
                .param("visit", visit)
                .param("actor", actor)
                .query(Boolean.class)
                .single();
    }

    public boolean hasChartAccessState(UUID encounter) {
        return jdbcClient.sql("SELECT EXISTS (" + PAID_ROOMS + """
                        AND e.id = :id AND (
                            (e.status = 'in_progress' AND t.status = 'serving')
                            OR (e.status = 'paused' AND t.status = 'paused')
                            OR (e.status = 'completed' AND t.status = 'served')
                            OR (e.status = 'left_during_care' AND t.status = 'cancelled')
                        ))
                        """)
                .param("id", encounter)
                .query(Boolean.class)
                .single();
    }

    public Optional<RoomState> findEncounter(UUID id, boolean lock) {
        String lockingClause = lock ? " FOR UPDATE OF e, t" : "";

        return jdbcClient.sql(PAID_ROOMS + " AND e.id = :id" + lockingClause)
                .param("id", id)
                .query((row, index) -> state(row))
                .optional();
    }

    public Optional<RoomState> findTicket(UUID room, UUID id) {
        return jdbcClient.sql(PAID_ROOMS + " AND r.id = :room AND t.id = :id")
                .param("room", room)
                .param("id", id)
                .query((row, index) -> state(row))
                .optional();
    }

    public List<RoomProgress> progress(UUID visit) {
        return jdbcClient.sql(PAID_ROOMS + " AND e.visit_id = :visit ORDER BY r.code, r.id")
                .param("visit", visit)
                .query((row, index) -> state(row).progress())
                .list();
    }

    public List<RoomState> assignedRooms(UUID doctor, UUID after, int limit) {
        return jdbcClient.sql(PAID_ROOMS + """
                        AND e.doctor_id = :doctor
                        AND (
                            (e.status IN ('arrived', 'in_progress') AND t.status = 'serving')
                            OR (e.status = 'paused' AND t.status = 'paused')
                            OR (e.status = 'completed' AND t.status = 'served')
                            OR (e.status = 'left_during_care' AND t.status = 'cancelled')
                        )
                        AND NOT EXISTS (SELECT 1 FROM outpatient_finalizations f
                                        WHERE f.visit_id = e.visit_id)
                        AND NOT EXISTS (SELECT 1 FROM outpatient_settlements s
                                        WHERE s.visit_id = e.visit_id)
                        AND (CAST(:after AS uuid) IS NULL OR e.id > :after)
                        ORDER BY e.id LIMIT :limit
                        """)
                .param("doctor", doctor)
                .param("after", after)
                .param("limit", limit)
                .query((row, index) -> state(row, row.getString("patient_name")))
                .list();
    }

    public List<RoomTicket> activeTickets(UUID room, LocalDate date, long after, int limit) {
        return jdbcClient.sql(PAID_ROOMS + """
                        AND r.id = :room AND c.clinic_date = :date AND t.ticket_number > :after
                        AND t.status IN ('waiting', 'missed', 'serving', 'paused')
                        ORDER BY t.ticket_number LIMIT :limit
                        """)
                .param("room", room)
                .param("date", date)
                .param("after", after)
                .param("limit", limit)
                .query((row, index) -> ticket(row))
                .list();
    }

    public Optional<RoomTicket> current(UUID room) {
        return jdbcClient.sql(PAID_ROOMS + " AND r.id = :room AND t.status = 'serving'")
                .param("room", room)
                .query((row, index) -> ticket(row))
                .optional();
    }

    public boolean isOccupied(UUID room) {
        return jdbcClient.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM outpatient_tickets
                            WHERE room_id = :room AND status = 'serving'
                        )
                        """)
                .param("room", room)
                .query(Boolean.class)
                .single();
    }

    public boolean hasOtherActiveCare(UUID patient, UUID encounter) {
        return jdbcClient.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM medical_encounters
                            WHERE patient_id = :patient AND id <> :encounter
                                AND room_id IS NOT NULL AND status IN ('arrived', 'in_progress')
                        )
                        """)
                .param("patient", patient)
                .param("encounter", encounter)
                .query(Boolean.class)
                .single();
    }

    public Optional<RoomState> next(UUID room, LocalDate date) {
        return jdbcClient.sql(PAID_ROOMS + """
                        AND r.id = :room AND c.clinic_date = :date
                        AND t.status = 'waiting' AND e.status = 'scheduled'
                        ORDER BY t.ticket_number LIMIT 1
                        """)
                .param("room", room)
                .param("date", date)
                .query((row, index) -> state(row))
                .optional();
    }

    public Optional<RoomCall> findCall(UUID id) {
        return jdbcClient.sql("""
                        SELECT ticket_id, actor_user_id FROM outpatient_room_calls
                        WHERE request_id = :id
                        """)
                .param("id", id)
                .query((row, index) -> new RoomCall(
                        row.getObject("ticket_id", UUID.class),
                        row.getObject("actor_user_id", UUID.class)
                ))
                .optional();
    }

    public void recordCall(UUID requestId, UUID ticket, UUID actor) {
        jdbcClient.sql("""
                        INSERT INTO outpatient_room_calls(request_id, ticket_id, actor_user_id)
                        VALUES (:request, :ticket, :actor)
                        """)
                .param("request", requestId)
                .param("ticket", ticket)
                .param("actor", actor)
                .update();
    }

    public void assignDoctor(RoomState state, UUID doctor, UUID actor) {
        jdbcClient.sql("UPDATE medical_encounters SET doctor_id = :doctor WHERE id = :id")
                .param("doctor", doctor)
                .param("id", state.progress().encounterId())
                .update();

        jdbcClient.sql("""
                        INSERT INTO outpatient_room_doctor_events(
                            encounter_id, visit_id, room_id, previous_doctor_id,
                            doctor_id, actor_user_id
                        )
                        VALUES (:encounter, :visit, :room, :previous, :doctor, :actor)
                        """)
                .param("encounter", state.progress().encounterId())
                .param("visit", state.progress().ticket().visitId())
                .param("room", state.progress().room().id())
                .param("previous", state.progress().doctorId())
                .param("doctor", doctor)
                .param("actor", actor)
                .update();
    }

    public void recordAttendingStaff(RoomState state, UUID actor) {
        jdbcClient.sql("""
                        INSERT INTO outpatient_room_staff_assignments(
                            encounter_id, visit_id, room_id, staff_user_id, assigned_by_user_id
                        )
                        VALUES (:encounter, :visit, :room, :actor, :actor)
                        ON CONFLICT (encounter_id, staff_user_id) WHERE ended_at IS NULL DO NOTHING
                        """)
                .param("encounter", state.progress().encounterId())
                .param("visit", state.progress().ticket().visitId())
                .param("room", state.progress().room().id())
                .param("actor", actor)
                .update();
    }

    public UUID changeStatus(RoomState state, String target, UUID actor, String reason) {
        return changeStatus(state, target, actor, reason, null);
    }

    public void recordDeparture(RoomState state, UUID actor, String reason, String clinicalNote) {
        changeStatus(state, "left_during_care", actor, reason, clinicalNote);
    }

    private UUID changeStatus(
            RoomState state,
            String target,
            UUID actor,
            String reason,
            String departureNote
    ) {
        OffsetDateTime occurredAt = jdbcClient.sql("""
                        UPDATE medical_encounters
                        SET status = :target,
                            started_at = CASE WHEN :target = 'in_progress' AND started_at IS NULL
                                THEN clock_timestamp()
                                ELSE started_at END,
                            ended_at = CASE WHEN :target IN ('completed', 'left_during_care')
                                OR (:target = 'skipped' AND started_at IS NOT NULL)
                                THEN greatest(clock_timestamp(), started_at) ELSE ended_at END,
                            resolved_by_user_id = CASE
                                WHEN :target IN ('completed', 'skipped', 'left_during_care')
                                THEN CAST(:actor AS uuid) ELSE NULL END,
                            resolved_at = CASE
                                WHEN :target IN ('completed', 'skipped', 'left_during_care')
                                THEN clock_timestamp() ELSE NULL END,
                            resolution_reason = CASE
                                WHEN :target IN ('skipped', 'left_during_care')
                                THEN :reason ELSE NULL END,
                            departure_note = :departureNote
                        WHERE id = :id RETURNING updated_at
                        """)
                .param("id", state.progress().encounterId())
                .param("target", target)
                .param("actor", actor)
                .param("reason", reason)
                .param("departureNote", departureNote)
                .query(OffsetDateTime.class)
                .single();

        return jdbcClient.sql("""
                        INSERT INTO encounter_status_histories(
                            encounter_id, from_status, to_status, actor_user_id, reason, occurred_at
                        )
                        VALUES (:id, :previous, :target, :actor, :reason, :occurred)
                        RETURNING id
                        """)
                .param("id", state.progress().encounterId())
                .param("previous", state.progress().status())
                .param("target", target)
                .param("actor", actor)
                .param("reason", reason)
                .param("occurred", occurredAt)
                .query(UUID.class)
                .single();
    }

    public int recordAwaitedOrders(UUID encounter, UUID history, List<UUID> orders) {
        return jdbcClient.sql("""
                        INSERT INTO outpatient_room_awaited_orders(
                            pause_history_id, encounter_id, order_id
                        )
                        SELECT :history, o.ordering_encounter_id, o.id
                        FROM ancillary_orders o
                        WHERE o.ordering_encounter_id = :encounter
                            AND o.id IN (:orders) AND o.status <> 'cancelled'
                        """)
                .param("encounter", encounter)
                .param("history", history)
                .param("orders", orders)
                .update();
    }

    public List<UUID> unresolved(UUID encounter, boolean requiredOnly) {
        return jdbcClient.sql("""
                        SELECT o.id FROM ancillary_orders o
                        WHERE ordering_encounter_id = :encounter AND (NOT :required OR is_required)
                        """ + UNRESOLVED_WORK)
                .param("encounter", encounter)
                .param("required", requiredOnly)
                .query(UUID.class)
                .list();
    }

    public List<PendingAncillaryOrder> unresolvedForVisit(UUID visit) {
        return jdbcClient.sql("""
                        SELECT o.id, CASE
                            WHEN EXISTS (SELECT 1 FROM ancillary_result_drafts d WHERE d.order_id = o.id)
                                THEN 'verify_result'
                            WHEN EXISTS (SELECT 1 FROM ancillary_performances p WHERE p.order_id = o.id)
                                OR o.status = 'completed' THEN 'record_or_verify_result'
                            WHEN EXISTS (SELECT 1 FROM ancillary_work_starts s WHERE s.order_id = o.id)
                                THEN 'complete_performance'
                            WHEN e.status = 'left_during_care' THEN 'record_refusal_and_cancel'
                            ELSE 'perform_or_cancel'
                        END AS action
                        FROM ancillary_orders o
                        JOIN medical_encounters e ON e.id = o.ordering_encounter_id
                        WHERE o.visit_id = :visit
                        """ + UNRESOLVED_WORK)
                .param("visit", visit)
                .query(PendingAncillaryOrder.class)
                .list();
    }

    public record PendingAncillaryOrder(
            UUID id,

            String action
    ) {
    }

    public Optional<RoomProgress> findPaidRoomProgress(UUID encounter, boolean lock) {
        return findEncounter(encounter, lock).map(RoomState::progress);
    }

    public List<UUID> prescriptionDrafts(UUID encounter) {
        return jdbcClient.sql("""
                        SELECT id FROM prescriptions WHERE encounter_id = :encounter
                          AND status = 'draft' ORDER BY id LIMIT 50
                        """)
                .param("encounter", encounter).query(UUID.class).list();
    }

    private static RoomTicket ticket(ResultSet row) throws SQLException {
        return new RoomTicket(
                row.getObject("ticket_id", UUID.class),
                row.getObject("visit_id", UUID.class),
                row.getObject("encounter_id", UUID.class),
                row.getObject("room_id", UUID.class),
                row.getObject("clinic_date", LocalDate.class),
                row.getLong("ticket_number"),
                row.getString("ticket_status"),
                instant(row, "changed_at")
        );
    }

    private static RoomState state(ResultSet row) throws SQLException {
        return state(row, null);
    }

    private static RoomState state(ResultSet row, String patientName) throws SQLException {
        RoomTicket ticket = ticket(row);
        Room room = new Room(ticket.roomId(), row.getString("code"), row.getString("name"));
        RoomProgress progress = new RoomProgress(
                ticket.encounterId(),
                room,
                ticket,
                row.getObject("doctor_id", UUID.class),
                row.getString("room_status"),
                instant(row, "updated_at"),
                instant(row, "started_at"),
                instant(row, "resolved_at"),
                awaitedResults(row),
                patientName
        );

        return new RoomState(
                progress, row.getObject("patient_id", UUID.class),
                row.getString("clinical_conclusion"),
                row.getObject("resolved_by_user_id", UUID.class),
                row.getString("resolution_reason"),
                row.getString("departure_note")
        );
    }

    private static AwaitedResults awaitedResults(ResultSet row) throws SQLException {
        var awaited = row.getArray("order_ids");

        if (awaited == null) {
            return null;
        }

        List<UUID> pendingIds = ids(row, "pending_ids");
        List<UUID> cancelledIds = ids(row, "cancelled_ids");

        return new AwaitedResults(
                List.of((UUID[]) awaited.getArray()),
                pendingIds,
                cancelledIds,
                pendingIds.isEmpty() && cancelledIds.isEmpty()
        );
    }

    private static List<UUID> ids(ResultSet row, String column) throws SQLException {
        var values = row.getArray(column);

        return values == null ? List.of() : List.of((UUID[]) values.getArray());
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        OffsetDateTime value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    public record RoomState(
            RoomProgress progress,
            UUID patientId,
            String conclusion,

            UUID resolvedBy,

            String resolutionReason,

            String departureNote
    ) {
    }

    public record RoomCall(
            UUID ticketId,
            UUID actor
    ) {
    }
}
