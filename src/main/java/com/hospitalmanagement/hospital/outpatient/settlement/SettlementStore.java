package com.hospitalmanagement.hospital.outpatient.settlement;

import com.hospitalmanagement.hospital.outpatient.settlement.SettlementDtos.Allocation;
import com.hospitalmanagement.hospital.outpatient.settlement.SettlementDtos.Breakdown;
import com.hospitalmanagement.hospital.outpatient.settlement.SettlementDtos.Outcome;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class SettlementStore {
    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    public State state(UUID visit) {
        List<Allocation> rooms = allocations(visit);

        return jdbcClient.sql("""
                        SELECT v.revision, b.*,
                            (SELECT count(*) FROM medical_encounters e
                             WHERE e.visit_id = v.id AND e.room_id IS NOT NULL) AS room_count,
                            EXISTS (SELECT 1 FROM ancillary_orders o WHERE o.visit_id = v.id)
                                AS has_ancillary,
                            outpatient_settlement_work_pending(v.id) AS pending_work
                        FROM outpatient_settlement_balances b
                        JOIN outpatient_visits v ON v.id = b.visit_id
                        WHERE v.id = :visit
                        """)
                .param("visit", visit)
                .query((row, index) -> new State(
                        row.getLong("revision"),
                        row.getLong("exam_count"),
                        row.getLong("room_count"),
                        row.getBigDecimal("allocated_vnd"),
                        row.getBoolean("has_ancillary"),
                        row.getBoolean("pending_work"),
                        row.getBigDecimal("patient_due_vnd"),
                        row.getBigDecimal("previously_paid_vnd"),
                        new Breakdown(
                                row.getBigDecimal("exam_vnd"),
                                rooms,
                                row.getBigDecimal("refund_vnd"),
                                row.getBigDecimal("ancillary_vnd"),
                                row.getBigDecimal("bhyt_covered_vnd"),
                                row.getBigDecimal("deposits_vnd"),
                                row.getBigDecimal("balance_vnd")
                        )
                ))
                .single();
    }

    private List<Allocation> allocations(UUID visit) {
        return jdbcClient.sql("""
                        SELECT encounter_id, room_id, movement_id, status,
                               started_at IS NOT NULL AS care_started,
                               collected_vnd, refundable_vnd
                        FROM outpatient_settlement_allocations
                        WHERE visit_id = :visit ORDER BY encounter_id
                        """)
                .param("visit", visit)
                .query(Allocation.class)
                .list();
    }

    public Optional<Posted> posted(UUID visit) {
        return jdbcClient.sql("""
                        SELECT s.*, m.kind, c.reason
                        FROM outpatient_settlements s
                        LEFT JOIN outpatient_money_movements m ON m.id = s.balancing_movement_id
                        LEFT JOIN outpatient_administrative_closures c ON c.visit_id = s.visit_id
                        WHERE s.visit_id = :visit
                        """)
                .param("visit", visit)
                .query((row, index) -> {
                    String snapshot = row.getString("breakdown");
                    String reason = row.getString("reason");

                    return new Posted(
                            row.getObject("request_id", UUID.class),
                            row.getString("review_token"),
                            new Outcome(
                                    visit,
                                    row.getObject("cashier_user_id", UUID.class),
                                    row.getObject("settled_at", OffsetDateTime.class).toInstant(),
                                    reason == null ? "clinical" : "administrative",
                                    reason,
                                    row.getObject("balancing_movement_id", UUID.class),
                                    row.getString("kind"),
                                    row.getBigDecimal("patient_due_vnd")
                                            .subtract(row.getBigDecimal("previously_paid_vnd")),
                                    snapshot == null
                                            ? null
                                            : objectMapper.readValue(snapshot, Breakdown.class)
                            )
                    );
                })
                .optional();
    }

    public boolean requestUsed(UUID actor, UUID requestId) {
        return jdbcClient.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM outpatient_settlements
                            WHERE cashier_user_id = :actor AND request_id = :request
                        )
                        """)
                .param("actor", actor)
                .param("request", requestId)
                .query(Boolean.class)
                .single();
    }

    public void closeAdministratively(UUID visit, UUID actor, String reason) {
        jdbcClient.sql("""
                        INSERT INTO outpatient_administrative_closures(visit_id, cashier_user_id, reason)
                        VALUES (:visit, :actor, :reason)
                        """)
                .param("visit", visit)
                .param("actor", actor)
                .param("reason", reason)
                .update();
    }

    public UUID postMovement(UUID visit, UUID actor, UUID request, BigDecimal balance) {
        String kind = balance.signum() > 0 ? "settlement_collection" : "settlement_refund";

        return jdbcClient.sql("""
                        INSERT INTO outpatient_money_movements(
                            visit_id, kind, amount_vnd, actor_user_id, request_key
                        ) VALUES (:visit, :kind, :amount, :actor, :key)
                        RETURNING id
                        """)
                .param("visit", visit)
                .param("kind", kind)
                .param("amount", balance.abs().longValueExact())
                .param("actor", actor)
                .param("key", "settlement-" + request)
                .query(UUID.class)
                .single();
    }

    public void insert(
            UUID visit,
            UUID actor,
            UUID requestId,
            String token,
            State state,
            UUID movement
    ) {
        jdbcClient.sql("""
                        INSERT INTO outpatient_settlements(
                            visit_id, cashier_user_id, request_id, review_token,
                            patient_due_vnd, bhyt_covered_vnd, previously_paid_vnd,
                            balancing_movement_id, breakdown
                        ) VALUES (:visit, :actor, :request, :token,
                            :due, :covered, :paid, :movement, CAST(:breakdown AS jsonb))
                        """)
                .param("visit", visit)
                .param("actor", actor)
                .param("request", requestId)
                .param("token", token)
                .param("due", state.patientDue().longValueExact())
                .param("covered", state.breakdown().bhytCoveredVnd().longValueExact())
                .param("paid", state.previouslyPaid().longValueExact())
                .param("movement", movement)
                .param("breakdown", objectMapper.writeValueAsString(state.breakdown()))
                .update();
    }

    public record State(
            long revision,

            long examCount,

            long roomCount,

            BigDecimal allocatedVnd,

            boolean hasAncillary,

            boolean pendingWork,

            BigDecimal patientDue,

            BigDecimal previouslyPaid,

            Breakdown breakdown
    ) {
    }

    public record Posted(
            UUID requestId,

            String token,

            Outcome outcome
    ) {
    }
}
