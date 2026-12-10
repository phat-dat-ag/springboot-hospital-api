package com.hospitalmanagement.hospital.outpatient.ancillary;

import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.ApprovedOrder;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.Authorization;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.Balance;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.Deposit;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryOrderStore.OrderState;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
class AncillaryFinanceStore {
    private final JdbcClient jdbc;

    public Optional<PaidVisit> paidVisit(UUID id) {
        return jdbc.sql("""
                        SELECT v.id, v.payment_category, v.revision, v.patient_id,
                            EXISTS (
                                SELECT 1 FROM outpatient_finalizations f WHERE f.visit_id = v.id
                            ) AS finalized
                        FROM outpatient_visits v
                        JOIN patients p ON p.id = v.patient_id AND p.deleted_at IS NULL
                        WHERE v.id = :visit AND v.payment_category IS NOT NULL AND EXISTS (
                            SELECT 1 FROM active_outpatient_money_movements m
                            WHERE m.visit_id = v.id AND m.kind = 'examination_payment'
                        )
                        """)
                .param("visit", id)
                .query((row, index) -> new PaidVisit(
                        id,
                        row.getString("payment_category"),
                        row.getLong("revision"),
                        row.getObject("patient_id", UUID.class),
                        row.getBoolean("finalized")
                ))
                .optional();
    }

    public Balance balance(UUID visit) {
        return jdbc.sql("""
                        WITH money AS (
                            SELECT coalesce(sum(amount_vnd) FILTER (
                                       WHERE kind = 'examination_payment'), 0) AS exam,
                                   coalesce(sum(amount_vnd) FILTER (
                                       WHERE kind = 'ancillary_deposit'), 0) AS deposit,
                                   coalesce(sum(amount_vnd) FILTER (
                                       WHERE kind = 'ancillary_top_up'), 0) AS top_up
                            FROM active_outpatient_money_movements WHERE visit_id = :visit
                        ), costs AS (
                            SELECT coalesce(sum(c.patient_pay_vnd) FILTER (
                                       WHERE work.order_id IS NULL), 0) AS committed,
                                   coalesce(sum(c.patient_pay_vnd) FILTER (
                                       WHERE work.order_id IS NOT NULL), 0) AS performed,
                                   count(*) FILTER (WHERE c.patient_pay_vnd IS NULL) AS unpriced
                            FROM ancillary_authorization_orders c
                            JOIN ancillary_orders o ON o.id = c.order_id
                            LEFT JOIN ancillary_performances work ON work.order_id = o.id
                            WHERE c.visit_id = :visit AND o.status <> 'cancelled'
                        ), estimates AS (
                            SELECT coalesce(sum(estimated_patient_pay_vnd), 0) AS known,
                                   count(*) FILTER (WHERE estimated_patient_pay_vnd IS NULL) AS unknown
                            FROM ancillary_orders WHERE visit_id = :visit AND status <> 'cancelled'
                        )
                        SELECT *, deposit + top_up - committed - performed AS available
                        FROM money CROSS JOIN costs CROSS JOIN estimates
                        """)
                .param("visit", visit)
                .query((row, index) -> new Balance(
                        row.getBigDecimal("exam"),
                        row.getBigDecimal("deposit"),
                        row.getBigDecimal("top_up"),
                        row.getBigDecimal("committed"),
                        row.getBigDecimal("performed"),
                        row.getLong("unpriced") == 0 ? row.getBigDecimal("available") : null,
                        row.getBigDecimal("known"),
                        row.getLong("unknown")
                ))
                .single();
    }

    public Optional<ApprovalRecord> findApproval(UUID actor, String key) {
        return jdbc.sql("""
                        SELECT a.id, a.visit_id, a.decision, a.authorized_at, a.request_digest,
                               a.cashier_explanation, a.defer_to_settlement,
                               m.id AS payment_id, m.amount_vnd
                        FROM ancillary_authorizations a
                        LEFT JOIN outpatient_money_movements m ON m.id = a.funding_movement_id
                        WHERE a.cashier_user_id = :actor AND a.request_key = :key
                        """)
                .param("actor", actor)
                .param("key", key)
                .query((row, index) -> new ApprovalRecord(
                        new Authorization(
                                row.getObject("id", UUID.class),
                                row.getObject("visit_id", UUID.class),
                                actor,
                                row.getString("decision"),
                                row.getObject("payment_id", UUID.class),
                                row.getObject("amount_vnd", Long.class),
                                AncillaryOrderStore.instant(row, "authorized_at"),
                                List.of(),
                                row.getString("cashier_explanation"),
                                row.getBoolean("defer_to_settlement")
                        ),
                        row.getString("request_digest")
                ))
                .optional();
    }

    public Authorization withOrders(Authorization header) {
        List<ApprovedOrder> orders = jdbc.sql("""
                        SELECT order_id, patient_pay_vnd, coverage_reference
                        FROM ancillary_authorization_orders WHERE authorization_id = :id
                        ORDER BY order_id
                        """)
                .param("id", header.id())
                .query((row, index) -> new ApprovedOrder(
                        row.getObject("order_id", UUID.class),
                        row.getLong("patient_pay_vnd"),
                        row.getString("coverage_reference")
                ))
                .list();

        return new Authorization(
                header.id(),
                header.visitId(),
                header.cashierId(),
                header.decision(),
                header.paymentId(),
                header.receivedVnd(),
                header.authorizedAt(),
                orders,
                header.cashierExplanation(),
                header.deferToSettlement()
        );
    }

    public UUID postMoney(
            UUID actor,
            UUID visit,
            String key,
            String kind,
            long amount,
            String reason,
            String digest
    ) {
        return jdbc.sql("""
                        INSERT INTO outpatient_money_movements(
                            visit_id, kind, amount_vnd, actor_user_id, request_key,
                            reason, ancillary_deposit_digest
                        ) VALUES (:visit, :kind, :amount, :actor, :key, :reason, :digest)
                        RETURNING id
                        """)
                .param("visit", visit)
                .param("kind", kind)
                .param("amount", amount)
                .param("actor", actor)
                .param("key", key)
                .param("reason", reason)
                .param("digest", digest)
                .query(UUID.class)
                .single();
    }

    public Optional<DepositRecord> findDeposit(UUID actor, String key) {
        return jdbc.sql("""
                        SELECT id, visit_id, amount_vnd, kind, reason, posted_at,
                               ancillary_deposit_digest
                        FROM outpatient_money_movements
                        WHERE actor_user_id = :actor AND request_key = :key
                        """)
                .param("actor", actor)
                .param("key", key)
                .query((row, index) -> new DepositRecord(
                        new Deposit(
                                row.getObject("id", UUID.class),
                                row.getObject("visit_id", UUID.class),
                                actor,
                                row.getLong("amount_vnd"),
                                row.getString("kind"),
                                row.getString("reason"),
                                AncillaryOrderStore.instant(row, "posted_at")
                        ),
                        row.getString("ancillary_deposit_digest")
                ))
                .optional();
    }

    public void approve(
            UUID id,
            UUID visit,
            UUID actor,
            String key,
            String digest,
            String decision,
            long assessed,
            UUID payment,
            String explanation,
            boolean deferred
    ) {
        jdbc.sql("""
                        INSERT INTO ancillary_authorizations (
                            id, visit_id, cashier_user_id, request_key, request_digest,
                            decision, assessed_deposit_vnd, funding_movement_id,
                            cashier_explanation, defer_to_settlement
                        ) VALUES (
                            :id, :visit, :actor, :key, :digest, :decision, :assessed, :payment,
                            :explanation, :deferred
                        )
                        """)
                .param("id", id)
                .param("visit", visit)
                .param("actor", actor)
                .param("key", key)
                .param("digest", digest)
                .param("decision", decision)
                .param("assessed", assessed)
                .param("payment", payment)
                .param("explanation", explanation)
                .param("deferred", deferred)
                .update();
    }

    public void cover(UUID approval, UUID visit, ApprovedOrder order) {
        jdbc.sql("""
                        INSERT INTO ancillary_authorization_orders(
                            order_id, authorization_id, visit_id, patient_pay_vnd,
                            coverage_reference
                        ) VALUES (:order, :approval, :visit, :amount, :reference)
                        """)
                .param("order", order.orderId())
                .param("approval", approval)
                .param("visit", visit)
                .param("amount", order.patientPayVnd())
                .param("reference", order.coverageReference())
                .update();
    }

    public void perform(OrderState state, UUID actor) {
        var order = state.order();
        long patientPay = order.confirmedPatientPayVnd();

        jdbc.sql("""
                        INSERT INTO ancillary_performances(order_id, visit_id, performer_user_id)
                        VALUES (:order, :visit, :actor)
                        """)
                .param("visit", order.visitId())
                .param("order", order.id())
                .param("actor", actor)
                .update();

        jdbc.sql("""
                        INSERT INTO outpatient_charges(
                            visit_id, ancillary_order_id, patient_pay_vnd, bhyt_covered_vnd,
                            actor_user_id, request_key
                        ) VALUES (:visit, :order, :patient, :covered, :actor, :key)
                        """)
                .param("visit", order.visitId())
                .param("order", order.id())
                .param("patient", patientPay)
                .param("covered", order.priceVnd() - patientPay)
                .param("actor", actor)
                .param("key", "ancillary-" + order.id())
                .update();
    }

    record PaidVisit(
            UUID id,
            String category,
            long revision,
            UUID patientId,
            boolean finalized
    ) {
    }

    record ApprovalRecord(
            Authorization authorization,
            String digest
    ) {
    }

    public record DepositRecord(
            Deposit deposit,

            String digest
    ) {
    }
}
