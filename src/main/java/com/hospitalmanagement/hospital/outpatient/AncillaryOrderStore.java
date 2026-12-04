package com.hospitalmanagement.hospital.outpatient;

import com.hospitalmanagement.hospital.outpatient.AncillaryDtos.CatalogService;
import com.hospitalmanagement.hospital.outpatient.AncillaryDtos.CreateOrder;
import com.hospitalmanagement.hospital.outpatient.AncillaryDtos.Order;
import com.hospitalmanagement.hospital.outpatient.AncillaryDtos.WorkItem;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class AncillaryOrderStore {
    private static final String ORDER_QUERY = """
            SELECT o.id, o.visit_id, o.ordering_encounter_id, o.ordering_doctor_id,
                   o.ordered_by_user_id, o.clinical_request, o.is_required, o.status,
                   o.price_vnd AS applied_price, o.estimated_patient_pay_vnd,
                   o.performer_user_id, o.ordered_at, o.resolved_at, v.payment_category,
                   e.patient_id, s.id AS service_id, s.code, s.name, s.service_kind,
                   coverage.authorization_id, coverage.patient_pay_vnd, work.performed_at,
                   draft.draft_id
            FROM ancillary_orders o
            JOIN ancillary_services s ON s.id = o.service_id
            JOIN outpatient_visits v ON v.id = o.visit_id
            JOIN medical_encounters e ON e.id = o.ordering_encounter_id
            JOIN patients p ON p.id = e.patient_id AND p.deleted_at IS NULL
            LEFT JOIN ancillary_authorization_orders coverage ON coverage.order_id = o.id
            LEFT JOIN ancillary_performances work ON work.order_id = o.id
            LEFT JOIN ancillary_result_drafts draft ON draft.order_id = o.id
            WHERE o.order_request_key IS NOT NULL
            """;

    private final JdbcClient jdbc;

    List<CatalogService> catalog(UUID after, int limit) {
        return jdbc.sql("""
                        SELECT id, code, name, service_kind, price_vnd,
                               estimated_bhyt_patient_pay_vnd
                        FROM ancillary_services WHERE is_active AND price_vnd IS NOT NULL
                            AND (CAST(:after AS uuid) IS NULL OR id > :after)
                        ORDER BY id LIMIT :limit
                        """)
                .param("after", after)
                .param("limit", limit)
                .query((row, index) -> catalogService(row))
                .list();
    }

    Optional<CatalogService> findService(UUID id) {
        return jdbc.sql("""
                        SELECT id, code, name, service_kind, price_vnd,
                               estimated_bhyt_patient_pay_vnd
                        FROM ancillary_services
                        WHERE id = :id AND is_active AND price_vnd IS NOT NULL
                        FOR SHARE
                        """)
                .param("id", id)
                .query((row, index) -> catalogService(row))
                .optional();
    }

    Optional<OrderState> find(UUID id) {
        return jdbc.sql(ORDER_QUERY + " AND o.id = :id")
                .param("id", id)
                .query((row, index) -> state(row))
                .optional();
    }

    Optional<OrderState> findRequest(UUID actor, String key) {
        return jdbc.sql(ORDER_QUERY + """
                        AND o.ordered_by_user_id = :actor AND o.order_request_key = :key
                        """)
                .param("actor", actor)
                .param("key", key)
                .query((row, index) -> state(row))
                .optional();
    }

    List<OrderState> forRoom(UUID encounter, UUID after, int limit) {
        return jdbc.sql(ORDER_QUERY + """
                        AND o.ordering_encounter_id = :encounter
                        AND (CAST(:after AS uuid) IS NULL OR o.id > :after)
                        ORDER BY o.id LIMIT :limit
                        """)
                .param("encounter", encounter)
                .param("after", after)
                .param("limit", limit)
                .query((row, index) -> state(row))
                .list();
    }

    List<Order> forVisit(UUID visit, UUID after, int limit) {
        return jdbc.sql(ORDER_QUERY + """
                        AND o.visit_id = :visit AND (CAST(:after AS uuid) IS NULL OR o.id > :after)
                        ORDER BY o.id LIMIT :limit
                        """)
                .param("visit", visit)
                .param("after", after)
                .param("limit", limit)
                .query((row, index) -> state(row).item().order())
                .list();
    }

    List<OrderState> worklist(UUID service, UUID after, int limit) {
        return jdbc.sql(ORDER_QUERY + """
                        AND o.service_id = :service AND o.status IN ('ordered', 'in_progress')
                        AND (CAST(:after AS uuid) IS NULL OR o.id > :after)
                        ORDER BY o.id LIMIT :limit
                        """)
                .param("service", service)
                .param("after", after)
                .param("limit", limit)
                .query((row, index) -> state(row))
                .list();
    }

    Optional<Boolean> grant(UUID service, UUID actor, boolean lock) {
        return jdbc.sql("""
                        SELECT can_verify FROM ancillary_staff_assignments
                        WHERE service_id = :service AND staff_user_id = :actor AND ended_at IS NULL
                        """ + (lock ? " FOR SHARE" : ""))
                .param("service", service)
                .param("actor", actor)
                .query(Boolean.class)
                .optional();
    }

    UUID create(
            UUID visit,
            UUID encounter,
            UUID doctor,
            UUID actor,
            String key,
            CreateOrder request,
            CatalogService service,
            Long estimate
    ) {
        return jdbc.sql("""
                        INSERT INTO ancillary_orders (
                            visit_id, ordering_encounter_id, ordering_doctor_id, ordered_by_user_id,
                            service_id, is_required, order_request_key, clinical_request, price_vnd,
                            estimated_patient_pay_vnd
                        ) VALUES (
                            :visit, :encounter, :doctor, :actor, :service, :required, :key,
                            :clinical, :price, :estimate
                        ) RETURNING id
                        """)
                .param("visit", visit)
                .param("encounter", encounter)
                .param("doctor", doctor)
                .param("actor", actor)
                .param("service", service.id())
                .param("required", request.required())
                .param("key", key)
                .param("clinical", request.clinicalRequest())
                .param("price", service.priceVnd())
                .param("estimate", estimate)
                .query(UUID.class)
                .single();
    }

    void changeStatus(UUID id, String target, UUID actor, String reason) {
        jdbc.sql("""
                        UPDATE ancillary_orders SET status = :target,
                            performer_user_id = CASE WHEN :target = 'in_progress'
                                THEN CAST(:actor AS uuid) ELSE performer_user_id END,
                            resolved_at = CASE WHEN :target IN ('completed', 'cancelled')
                                THEN clock_timestamp() ELSE NULL END,
                            cancellation_reason = :reason
                        WHERE id = :id
                        """)
                .param("id", id)
                .param("target", target)
                .param("actor", actor)
                .param("reason", reason)
                .update();
    }

    void event(UUID order, String status, UUID actor, String reason, UUID audit) {
        jdbc.sql("""
                        INSERT INTO ancillary_order_events(
                            order_id, status, actor_user_id, reason, audit_id
                        ) VALUES (:order, :status, :actor, :reason, :audit)
                        """)
                .param("order", order)
                .param("status", status)
                .param("actor", actor)
                .param("reason", reason)
                .param("audit", audit)
                .update();
    }

    UUID audit(UUID patient, UUID actor, UUID order, String operation, String reason) {
        return jdbc.sql("""
                        INSERT INTO clinical_audit_logs(
                            patient_id, actor_user_id, actor_type, operation,
                            entity_type, entity_id, reason_code
                        ) VALUES (:patient, :actor, 'user', :operation,
                            'ancillary_orders', :order, :reason)
                        RETURNING id
                        """)
                .param("patient", patient)
                .param("actor", actor)
                .param("order", order)
                .param("operation", operation)
                .param("reason", reason)
                .query(UUID.class)
                .single();
    }

    void auditRead(OrderState order, UUID actor, String purpose) {
        auditRead(order.patientId(), actor, "ancillary_orders", order.order().id(), purpose);
    }

    void auditRead(UUID patient, UUID actor, String entityType, UUID entityId, String purpose) {
        jdbc.sql("""
                        INSERT INTO medical_record_access_logs(
                            patient_id, actor_user_id, actor_type, operation,
                            entity_type, entity_id, purpose_code, outcome
                        ) VALUES (:patient, :actor, 'user', 'view',
                            :entity, :id, :purpose, 'allowed')
                        """)
                .param("patient", patient)
                .param("actor", actor)
                .param("entity", entityType)
                .param("id", entityId)
                .param("purpose", purpose)
                .update();
    }

    List<UUID> unresolved(UUID encounter, boolean requiredOnly) {
        return jdbc.sql("""
                        SELECT o.id FROM ancillary_orders o
                        WHERE ordering_encounter_id = :encounter AND (NOT :required OR is_required)
                          AND (o.status IN ('ordered', 'in_progress') OR (
                            o.status = 'completed' AND NOT EXISTS (
                                SELECT 1 FROM ancillary_result_revisions r WHERE r.order_id = o.id
                            ) AND NOT EXISTS (
                                SELECT 1 FROM lab_orders lab
                                JOIN lab_order_items item ON item.lab_order_id = lab.id
                                JOIN lab_results result ON result.lab_order_item_id = item.id
                                WHERE lab.ancillary_order_id = o.id AND result.status = 'verified'
                            )
                          ))
                        ORDER BY o.id LIMIT 50
                        """)
                .param("encounter", encounter)
                .param("required", requiredOnly)
                .query(UUID.class)
                .list();
    }

    static Instant instant(ResultSet row, String column) throws SQLException {
        OffsetDateTime value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static CatalogService catalogService(ResultSet row) throws SQLException {
        return new CatalogService(
                row.getObject("id", UUID.class),
                row.getString("code"),
                row.getString("name"),
                row.getString("service_kind"),
                row.getLong("price_vnd"),
                row.getObject("estimated_bhyt_patient_pay_vnd", Long.class)
        );
    }

    private static OrderState state(ResultSet row) throws SQLException {
        long price = row.getLong("applied_price");
        String status = row.getString("status");
        UUID authorization = row.getObject("authorization_id", UUID.class);
        Instant performedAt = instant(row, "performed_at");
        boolean hasDraft = row.getObject("draft_id") != null;
        CatalogService service = new CatalogService(
                row.getObject("service_id", UUID.class),
                row.getString("code"),
                row.getString("name"),
                row.getString("service_kind"),
                price,
                null
        );
        Order order = new Order(
                row.getObject("id", UUID.class),
                row.getObject("visit_id", UUID.class),
                row.getObject("ordering_encounter_id", UUID.class),
                row.getObject("ordering_doctor_id", UUID.class),
                service,
                row.getBoolean("is_required"),
                status,
                stage(status, authorization, performedAt, hasDraft),
                price,
                row.getObject("estimated_patient_pay_vnd", Long.class),
                row.getObject("patient_pay_vnd", Long.class),
                authorization,
                instant(row, "ordered_at"),
                performedAt,
                instant(row, "resolved_at")
        );

        return new OrderState(
                new WorkItem(order, row.getString("clinical_request")),
                row.getObject("patient_id", UUID.class),
                row.getObject("performer_user_id", UUID.class),
                row.getString("payment_category")
        );
    }

    private static String stage(
            String status,
            UUID authorization,
            Instant performedAt,
            boolean hasDraft
    ) {
        return switch (status) {
            case "ordered" -> authorization == null ? "awaiting_authorization" : "authorized";
            case "completed" -> hasDraft ? "correction_pending" : "verified";
            case "in_progress" -> {
                if (performedAt == null) {
                    yield "in_progress";
                }
                yield hasDraft ? "awaiting_verification" : "awaiting_result";
            }
            default -> status;
        };
    }

    record OrderState(WorkItem item, UUID patientId, UUID performerId, String category) {
        Order order() {
            return item.order();
        }
    }
}
