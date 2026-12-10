package com.hospitalmanagement.hospital.outpatient.finalization;

import com.hospitalmanagement.hospital.outpatient.finalization.FinalizationDtos.Blocker;
import com.hospitalmanagement.hospital.outpatient.finalization.FinalizationDtos.Evidence;
import com.hospitalmanagement.hospital.outpatient.finalization.FinalizationDtos.FinalizedVisit;
import com.hospitalmanagement.hospital.outpatient.finalization.FinalizationDtos.RoomClinical;
import com.hospitalmanagement.hospital.outpatient.finalization.FinalizationDtos.RoomOutcome;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
class FinalizationRepository {
    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    public boolean isPaid(UUID visit) {
        return jdbcClient.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM active_outpatient_money_movements
                            WHERE visit_id = :visit AND kind = 'examination_payment'
                        )
                        """)
                .param("visit", visit).query(Boolean.class).single();
    }

    public List<RoomOutcome> outcomes(UUID visit) {
        return jdbcClient.sql("""
                        SELECT e.id, e.room_id, r.code, r.name, e.doctor_id, e.status,
                               e.resolved_at, e.resolved_by_user_id, e.resolution_reason,
                               e.resolution_revision, e.departure_note
                        FROM medical_encounters e JOIN outpatient_rooms r ON r.id = e.room_id
                        WHERE e.visit_id = :visit ORDER BY e.id
                        """)
                .param("visit", visit)
                .query((row, index) -> {
                    OffsetDateTime resolvedAt = row.getObject("resolved_at", OffsetDateTime.class);
                    String status = row.getString("status");
                    String reason = row.getString("resolution_reason");

                    return new RoomOutcome(
                            row.getObject("id", UUID.class), row.getObject("room_id", UUID.class),
                            row.getString("code"), row.getString("name"),
                            row.getObject("doctor_id", UUID.class), row.getString("status"),
                            resolvedAt == null ? null : resolvedAt.toInstant(),
                            row.getObject("resolved_by_user_id", UUID.class),
                            "skipped".equals(status) ? reason : null,
                            row.getObject("resolution_revision", Long.class),
                            "left_during_care".equals(status) ? reason : null,
                            row.getString("departure_note")
                    );
                }).list();
    }

    public List<Blocker> drafts(UUID visit) {
        return jdbcClient.sql("""
                        SELECT p.id FROM prescriptions p
                        JOIN medical_encounters e ON e.id = p.encounter_id
                        WHERE e.visit_id = :visit AND p.status = 'draft' ORDER BY p.id LIMIT 50
                        """)
                .param("visit", visit)
                .query((row, i) -> new Blocker("PRESCRIPTION_DRAFT_PENDING",
                        row.getObject("id", UUID.class)))
                .list();
    }

    public List<Blocker> pendingCorrections(UUID visit) {
        return jdbcClient.sql("""
                        SELECT o.id FROM ancillary_orders o
                        JOIN ancillary_result_drafts d ON d.order_id = o.id
                        WHERE o.visit_id = :visit AND d.expected_revision > 0
                        ORDER BY o.id LIMIT 50
                        """)
                .param("visit", visit)
                .query((row, i) -> new Blocker("ANCILLARY_CORRECTION_PENDING",
                        row.getObject("id", UUID.class)))
                .list();
    }

    public List<RoomClinical> evidence(UUID visit) {
        return jdbcClient.sql("""
                WITH current_results AS (
                    SELECT DISTINCT ON (o.id, r.component_code)
                        o.ordering_encounter_id AS encounter_id, o.id AS order_id,
                        r.id, r.component_code, r.revision, r.reported_by_user_id,
                        r.verified_by_user_id, r.verified_at, r.numeric_value, r.text_value,
                        r.unit, r.attachment_id, r.audit_id, 'ancillary_result_revisions' AS source
                    FROM ancillary_orders o JOIN ancillary_result_revisions r ON r.order_id = o.id
                    WHERE o.visit_id = :visit AND o.status = 'completed'
                    ORDER BY o.id, r.component_code, r.revision DESC
                ), verified AS (
                    SELECT * FROM current_results
                    UNION ALL
                    SELECT o.ordering_encounter_id, o.id, result.id, result.component_code,
                           result.revision, NULL::uuid, result.verified_by_user_id,
                           result.verified_at, result.numeric_value, result.text_value,
                           result.units, NULL::uuid, NULL::uuid, 'lab_results'
                    FROM ancillary_orders o JOIN lab_orders lab ON lab.ancillary_order_id = o.id
                    JOIN lab_order_items item ON item.lab_order_id = lab.id
                    JOIN lab_results result ON result.lab_order_item_id = item.id
                    WHERE o.visit_id = :visit AND o.status = 'completed'
                        AND result.status = 'verified'
                        AND NOT EXISTS (SELECT 1 FROM current_results r WHERE r.order_id = o.id)
                )
                SELECT jsonb_build_object(
                    'encounterId', e.id, 'conclusion', e.clinical_conclusion,
                    'signedNoteIds', ARRAY(SELECT id FROM clinical_notes
                        WHERE encounter_id = e.id AND status = 'signed' ORDER BY id),
                    'activeDiagnosisIds', ARRAY(SELECT id FROM encounter_diagnoses
                        WHERE encounter_id = e.id AND status = 'active' ORDER BY id),
                    'prescriptions', COALESCE((
                        SELECT jsonb_agg(jsonb_build_object(
                            'id', p.id, 'number', p.prescription_number,
                            'prescriberId', p.prescribing_doctor_id,
                            'signedBy', p.signed_by_user_id, 'signedAt', p.signed_at,
                            'supersedesId', p.supersedes_prescription_id,
                            'items', COALESCE((
                                SELECT jsonb_agg(jsonb_build_object(
                                    'id', i.id, 'number', i.item_number,
                                    'medication', i.medication_snapshot,
                                    'dosage', i.dosage, 'administrationRoute', i.administration_route,
                                    'frequency', i.frequency, 'durationDays', i.duration_days,
                                    'startsOn', i.starts_on, 'endsOn', i.ends_on,
                                    'quantity', i.quantity, 'quantityUnit', i.quantity_unit,
                                    'instructions', i.instructions, 'asNeeded', i.as_needed
                                ) ORDER BY i.item_number)
                                FROM prescription_items i WHERE i.prescription_id = p.id
                            ), '[]'::jsonb)
                        ) ORDER BY p.id) FROM prescriptions p
                        WHERE p.encounter_id = e.id AND p.status = 'signed'
                    ), '[]'::jsonb),
                    'verifiedResults', COALESCE((
                        SELECT jsonb_agg(jsonb_build_object(
                            'id', r.id, 'orderId', r.order_id, 'source', r.source,
                            'componentCode', r.component_code, 'revision', r.revision,
                            'reportedBy', r.reported_by_user_id, 'verifiedBy', r.verified_by_user_id,
                            'verifiedAt', r.verified_at, 'numericValue', r.numeric_value,
                            'text', r.text_value, 'unit', r.unit,
                            'attachmentId', r.attachment_id, 'auditId', r.audit_id
                        ) ORDER BY r.order_id, r.component_code, r.id)
                        FROM verified r WHERE r.encounter_id = e.id
                    ), '[]'::jsonb)
                )::text AS evidence
                FROM medical_encounters e WHERE e.visit_id = :visit AND e.room_id IS NOT NULL
                ORDER BY e.id
                """)
                .param("visit", visit)
                .query((row, index) -> objectMapper.readValue(row.getString("evidence"), RoomClinical.class))
                .list();
    }

    public Optional<StoredFinalization> find(UUID visit) {
        return jdbcClient.sql("""
                        SELECT closing_encounter_id, finalized_by_doctor_id, finalized_by_user_id,
                               finalized_at, conclusion, request_id, review_token, evidence::text
                        FROM outpatient_finalizations WHERE visit_id = :visit
                        """)
                .param("visit", visit)
                .query((row, index) -> new StoredFinalization(
                        new FinalizedVisit(
                                visit, row.getObject("closing_encounter_id", UUID.class),
                                row.getObject("finalized_by_doctor_id", UUID.class),
                                row.getObject("finalized_by_user_id", UUID.class),
                                row.getObject("finalized_at", OffsetDateTime.class).toInstant(),
                                row.getString("conclusion"),
                                row.getString("evidence") == null ? null
                                        : objectMapper.readValue(row.getString("evidence"), Evidence.class)
                        ),
                        row.getObject("request_id", UUID.class), row.getString("review_token")
                ))
                .optional();
    }

    public void insert(
            UUID visit, UUID closingRoom, UUID doctor, UUID actor, UUID request,
            String reviewToken, String conclusion, String evidence
    ) {
        jdbcClient.sql("""
                        INSERT INTO outpatient_finalizations (
                            visit_id, closing_encounter_id, conclusion_encounter_id,
                            finalized_by_doctor_id, finalized_by_user_id, request_id,
                            review_token, conclusion, evidence
                        )
                        VALUES (:visit, :encounter, :encounter, :doctor, :actor, :request,
                                :reviewToken, :conclusion, CAST(:evidence AS jsonb))
                        """)
                .param("visit", visit).param("encounter", closingRoom).param("doctor", doctor)
                .param("actor", actor).param("request", request).param("reviewToken", reviewToken)
                .param("conclusion", conclusion).param("evidence", evidence).update();
    }

    public record StoredFinalization(
            FinalizedVisit view,

            UUID requestId,

            String reviewToken
    ) {
    }
}
