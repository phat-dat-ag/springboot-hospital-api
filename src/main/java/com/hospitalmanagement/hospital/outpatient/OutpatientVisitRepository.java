package com.hospitalmanagement.hospital.outpatient;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.PaymentCategory;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class OutpatientVisitRepository {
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
