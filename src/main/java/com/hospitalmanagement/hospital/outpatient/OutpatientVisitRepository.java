package com.hospitalmanagement.hospital.outpatient;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.PaymentCategory;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class OutpatientVisitRepository {
    private static final String LOOKUP_SCOPE = """
            FROM patients p
            JOIN outpatient_visits v ON v.patient_id = p.id AND v.payment_category IS NOT NULL
            JOIN outpatient_tickets t ON t.visit_id = v.id AND t.encounter_id IS NULL
                AND t.status <> 'cancelled'
            """;

    private static final String LOOKUP_FILTER = """
            WHERE p.deleted_at IS NULL AND p.medical_record_number = :mrn
              AND (CAST(:after AS uuid) IS NULL OR v.id > :after)
            """;

    private final JdbcClient jdbc;

    public Optional<VisitState> findVisit(UUID id, boolean lock) {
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

    public void lockVisit(UUID visit, boolean write) {
        String lockingClause = write ? " FOR UPDATE" : " FOR SHARE";
        jdbc.sql("""
                        SELECT id FROM outpatient_visits
                        WHERE id = :visit AND payment_category IS NOT NULL
                        """ + lockingClause)
                .param("visit", visit)
                .query(UUID.class)
                .optional()
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
    }

    public List<CashierVisit> findForCashier(VisitLookupRequest request, boolean settled) {
        return jdbc.sql("""
                        SELECT v.id AS visit_id, p.id AS patient_id, v.registration_date,
                               coalesce(t.reception_display_number, t.ticket_number) AS number,
                               s.settled_at,
                               EXISTS (
                                   SELECT 1 FROM active_outpatient_money_movements m
                                   WHERE m.visit_id = v.id AND m.kind = 'examination_payment'
                               ) AS paid,
                               EXISTS (SELECT 1 FROM outpatient_finalizations f
                                       WHERE f.visit_id = v.id) AS signed
                        """ + LOOKUP_SCOPE + """
                        LEFT JOIN outpatient_settlements s ON s.visit_id = v.id
                        LEFT JOIN outpatient_administrative_closures a ON a.visit_id = v.id
                        """ + LOOKUP_FILTER + """
                          AND ((:settled AND s.visit_id IS NOT NULL)
                               OR (NOT :settled AND s.visit_id IS NULL AND a.visit_id IS NULL))
                        ORDER BY v.id LIMIT :limit
                        """)
                .param("mrn", request.medicalRecordNumber().strip())
                .param("after", request.after())
                .param("settled", settled)
                .param("limit", request.size() + 1)
                .query(CashierVisit.class)
                .list();
    }

    public List<DispensingVisit> findSettledForPharmacy(VisitLookupRequest request) {
        return jdbc.sql("""
                        SELECT v.id AS visit_id, p.id AS patient_id, v.registration_date,
                               coalesce(t.reception_display_number, t.ticket_number) AS number,
                               s.settled_at
                        """ + LOOKUP_SCOPE + """
                        JOIN outpatient_settlements s ON s.visit_id = v.id
                        """ + LOOKUP_FILTER + """
                          AND EXISTS (
                              SELECT 1 FROM medical_encounters e
                              JOIN prescriptions rx ON rx.encounter_id = e.id
                              WHERE e.visit_id = v.id AND e.room_id IS NOT NULL
                                AND rx.status = 'signed'
                          )
                        ORDER BY v.id LIMIT :limit
                        """)
                .param("mrn", request.medicalRecordNumber().strip())
                .param("after", request.after())
                .param("limit", request.size() + 1)
                .query(DispensingVisit.class)
                .list();
    }

    public record CashierVisit(
            UUID visitId,

            UUID patientId,

            LocalDate registrationDate,

            long number,

            boolean paid,

            boolean signed,

            OffsetDateTime settledAt
    ) {
    }

    public record DispensingVisit(
            UUID visitId,

            UUID patientId,

            LocalDate registrationDate,

            long number,

            OffsetDateTime settledAt
    ) {
    }

    public record VisitState(
            UUID id,
            UUID patientId,
            PaymentCategory category,
            LocalDate date,
            UUID registrar,
            UUID ticketId
    ) {
    }
}
