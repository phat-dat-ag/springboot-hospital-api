package com.hospitalmanagement.hospital.outpatient.ancillary;

import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.CatalogService;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.CreateOrder;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.Order;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.ServiceGrant;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.WorkItem;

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
public class AncillaryOrderStore {
    private static final String ORDER_QUERY = """
            SELECT o.id, o.visit_id, o.ordering_encounter_id, o.ordering_doctor_id,
                   o.ordered_by_user_id, o.clinical_request, o.is_required, o.status,
                   o.price_vnd AS applied_price, o.estimated_patient_pay_vnd,
                   o.performer_user_id, o.ordered_at, o.resolved_at, v.payment_category,
                   e.patient_id, e.status AS room_status,
                   s.id AS service_id, s.code, s.name, s.service_kind,
                   coverage.authorization_id, coverage.patient_pay_vnd, work.performed_at,
                   COALESCE(started.started_at, work.performed_at) AS work_started_at,
                   draft.draft_id, o.tariff_id, tariff.bhyt_coverage_basis_points,
                   tariff.coverage_reference AS tariff_coverage_reference
            FROM ancillary_orders o
            JOIN ancillary_services s ON s.id = o.service_id
            JOIN outpatient_visits v ON v.id = o.visit_id
            JOIN medical_encounters e ON e.id = o.ordering_encounter_id
            JOIN patients p ON p.id = e.patient_id AND p.deleted_at IS NULL
            LEFT JOIN ancillary_authorization_orders coverage ON coverage.order_id = o.id
            LEFT JOIN ancillary_performances work ON work.order_id = o.id
            LEFT JOIN ancillary_work_starts started ON started.order_id = o.id
            LEFT JOIN ancillary_result_drafts draft ON draft.order_id = o.id
            LEFT JOIN ancillary_tariffs tariff ON tariff.id = o.tariff_id
            WHERE o.order_request_key IS NOT NULL
            """;

    private final JdbcClient jdbc;

    private static final String PRICED_SERVICES = """
            SELECT s.id, s.code, s.name, s.service_kind, coalesce(t.price_vnd, s.price_vnd) AS price_vnd,
                   CASE WHEN t.id IS NULL THEN s.estimated_bhyt_patient_pay_vnd
                        ELSE ancillary_bhyt_patient_share(t.price_vnd, t.bhyt_coverage_basis_points)
                   END AS estimated_bhyt_patient_pay_vnd,
                   t.id AS tariff_id, t.bhyt_coverage_basis_points,
                   t.coverage_reference AS tariff_coverage_reference
            FROM ancillary_services s
            LEFT JOIN ancillary_tariffs t ON t.service_id = s.id AND t.effective_dates @> CAST(:date AS date)
            WHERE s.is_active AND (t.id IS NOT NULL OR (s.price_vnd IS NOT NULL AND NOT EXISTS (
                SELECT 1 FROM ancillary_tariffs configured WHERE configured.service_id = s.id
            )))
            """;

    public List<CatalogService> catalog(UUID after, int limit, LocalDate date) {
        return jdbc.sql(PRICED_SERVICES + """
                        AND (CAST(:after AS uuid) IS NULL OR s.id > :after)
                        ORDER BY s.id LIMIT :limit
                        """)
                .param("date", date)
                .param("after", after)
                .param("limit", limit)
                .query((row, index) -> catalogService(row))
                .list();
    }

    public Optional<CatalogService> findService(UUID id, LocalDate date) {
        return jdbc.sql(PRICED_SERVICES + " AND s.id = :id FOR SHARE OF s")
                .param("date", date)
                .param("id", id)
                .query((row, index) -> catalogService(row))
                .optional();
    }

    public Optional<OrderState> find(UUID id) {
        return jdbc.sql(ORDER_QUERY + " AND o.id = :id")
                .param("id", id)
                .query((row, index) -> state(row))
                .optional();
    }

    public Optional<OrderState> findRequest(UUID actor, String key) {
        return jdbc.sql(ORDER_QUERY + """
                        AND o.ordered_by_user_id = :actor AND o.order_request_key = :key
                        """)
                .param("actor", actor)
                .param("key", key)
                .query((row, index) -> state(row))
                .optional();
    }

    public List<OrderState> forRoom(UUID encounter, UUID after, int limit) {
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

    public List<Order> forVisit(UUID visit, UUID after, int limit) {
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

    public List<OrderState> worklist(UUID service, UUID after, int limit) {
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

    public List<ServiceGrant> activeGrants(UUID actor, UUID after, int limit) {
        return jdbc.sql("""
                        SELECT s.id AS service_id, s.code, s.name, a.can_verify
                        FROM ancillary_staff_assignments a
                        JOIN ancillary_services s ON s.id = a.service_id
                        WHERE a.staff_user_id = :actor AND a.ended_at IS NULL
                          AND (CAST(:after AS uuid) IS NULL OR s.id > :after)
                        ORDER BY s.id LIMIT :limit
                        """)
                .param("actor", actor)
                .param("after", after)
                .param("limit", limit)
                .query(ServiceGrant.class)
                .list();
    }

    public Optional<Boolean> grant(UUID service, UUID actor, boolean lock) {
        return jdbc.sql("""
                        SELECT can_verify FROM ancillary_staff_assignments
                        WHERE service_id = :service AND staff_user_id = :actor AND ended_at IS NULL
                        """ + (lock ? " FOR SHARE" : ""))
                .param("service", service)
                .param("actor", actor)
                .query(Boolean.class)
                .optional();
    }

    public void recordWorkStart(UUID order, UUID visit, UUID actor) {
        jdbc.sql("""
                        INSERT INTO ancillary_work_starts(order_id, visit_id, performer_user_id)
                        VALUES (:order, :visit, :actor)
                        """)
                .param("order", order)
                .param("visit", visit)
                .param("actor", actor)
                .update();
    }

    public UUID create(
            UUID visit,
            UUID encounter,
            UUID doctor,
            UUID actor,
            String key,
            CreateOrder request,
            CatalogService service,
            Long estimate,
            LocalDate pricedOn
    ) {
        return jdbc.sql("""
                        INSERT INTO ancillary_orders (
                            visit_id, ordering_encounter_id, ordering_doctor_id, ordered_by_user_id,
                            service_id, is_required, order_request_key, clinical_request, price_vnd,
                            estimated_patient_pay_vnd, tariff_id, priced_on
                        ) VALUES (
                            :visit, :encounter, :doctor, :actor, :service, :required, :key,
                            :clinical, :price, :estimate, :tariff, :date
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
                .param("tariff", service.tariffId())
                .param("date", service.tariffId() == null ? null : pricedOn)
                .query(UUID.class)
                .single();
    }

    public void changeStatus(UUID id, String target, UUID actor, String reason) {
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

    public void event(UUID order, String status, UUID actor, String reason, UUID audit) {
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

    public UUID audit(UUID patient, UUID actor, UUID order, String operation, String reason) {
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

    public void auditRead(OrderState order, UUID actor, String purpose) {
        auditRead(order.patientId(), actor, "ancillary_orders", order.order().id(), purpose);
    }

    public void auditRead(UUID patient, UUID actor, String entityType, UUID entityId, String purpose) {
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
                row.getObject("estimated_bhyt_patient_pay_vnd", Long.class),
                row.getObject("tariff_id", UUID.class),
                row.getObject("bhyt_coverage_basis_points", Integer.class),
                row.getString("tariff_coverage_reference")
        );
    }

    private static OrderState state(ResultSet row) throws SQLException {
        long price = row.getLong("applied_price");
        String status = row.getString("status");
        UUID authorization = row.getObject("authorization_id", UUID.class);
        Instant performedAt = instant(row, "performed_at");
        Instant workStartedAt = instant(row, "work_started_at");
        boolean hasDraft = row.getObject("draft_id") != null;
        CatalogService service = new CatalogService(
                row.getObject("service_id", UUID.class),
                row.getString("code"),
                row.getString("name"),
                row.getString("service_kind"),
                price,
                null,
                row.getObject("tariff_id", UUID.class),
                row.getObject("bhyt_coverage_basis_points", Integer.class),
                row.getString("tariff_coverage_reference")
        );
        Order order = new Order(
                row.getObject("id", UUID.class),
                row.getObject("visit_id", UUID.class),
                row.getObject("ordering_encounter_id", UUID.class),
                row.getObject("ordering_doctor_id", UUID.class),
                service,
                row.getBoolean("is_required"),
                status,
                stage(status, authorization, workStartedAt, performedAt, hasDraft),
                price,
                row.getObject("estimated_patient_pay_vnd", Long.class),
                row.getObject("patient_pay_vnd", Long.class),
                authorization,
                instant(row, "ordered_at"),
                workStartedAt,
                performedAt,
                instant(row, "resolved_at")
        );

        return new OrderState(
                new WorkItem(order, row.getString("clinical_request")),
                row.getObject("patient_id", UUID.class),
                row.getObject("performer_user_id", UUID.class),
                row.getString("payment_category"),
                row.getString("room_status")
        );
    }

    private static String stage(
            String status,
            UUID authorization,
            Instant workStartedAt,
            Instant performedAt,
            boolean hasDraft
    ) {
        return switch (status) {
            case "ordered" -> authorization == null ? "awaiting_authorization" : "authorized";
            case "completed" -> hasDraft ? "correction_pending" : "verified";
            case "in_progress" -> {
                if (performedAt == null) {
                    yield workStartedAt == null ? "in_progress" : "work_started";
                }
                yield hasDraft ? "awaiting_verification" : "awaiting_result";
            }
            default -> status;
        };
    }

    public record OrderState(
            WorkItem item,
            UUID patientId,
            UUID performerId,
            String category,

            String roomStatus
    ) {
        public Order order() {
            return item.order();
        }

        public boolean roomDeparted() {
            return "left_during_care".equals(roomStatus);
        }
    }
}
