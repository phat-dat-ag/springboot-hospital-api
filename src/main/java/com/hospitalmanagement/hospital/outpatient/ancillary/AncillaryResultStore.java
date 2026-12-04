package com.hospitalmanagement.hospital.outpatient.ancillary;

import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.Draft;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.ResultValues;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.VerifiedResult;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
class AncillaryResultStore {
    private final JdbcClient jdbc;

    public Optional<Draft> draft(UUID order) {
        return jdbc.sql("""
                        SELECT * FROM ancillary_result_drafts WHERE order_id = :order
                        """)
                .param("order", order)
                .query((row, index) -> new Draft(
                        row.getObject("draft_id", UUID.class),
                        row.getInt("expected_revision"),
                        row.getObject("reported_by_user_id", UUID.class),
                        AncillaryOrderStore.instant(row, "reported_at"),
                        values(row)
                ))
                .optional();
    }

    public List<VerifiedResult> history(UUID order, Integer before, int size) {
        return jdbc.sql("""
                        SELECT * FROM ancillary_result_revisions
                        WHERE order_id = :order AND component_code = 'RESULT'
                            AND (CAST(:before AS integer) IS NULL OR revision < :before)
                        ORDER BY revision DESC LIMIT :size
                        """)
                .param("order", order)
                .param("before", before)
                .param("size", size)
                .query((row, index) -> new VerifiedResult(
                        row.getObject("id", UUID.class),
                        row.getInt("revision"),
                        row.getObject("replaces_revision", Integer.class),
                        row.getObject("reported_by_user_id", UUID.class),
                        AncillaryOrderStore.instant(row, "reported_at"),
                        row.getObject("verified_by_user_id", UUID.class),
                        AncillaryOrderStore.instant(row, "verified_at"),
                        row.getObject("audit_id", UUID.class),
                        values(row)
                ))
                .list();
    }

    public boolean attachmentInRoom(UUID attachment, UUID encounter, UUID patient) {
        return jdbc.sql("""
                        SELECT id FROM medical_attachments
                        WHERE id = :attachment AND encounter_id = :encounter
                            AND patient_id = :patient AND deleted_at IS NULL
                        FOR SHARE
                        """)
                .param("attachment", attachment)
                .param("encounter", encounter)
                .param("patient", patient)
                .query(UUID.class)
                .optional()
                .isPresent();
    }

    public Draft saveDraft(UUID order, int expectedRevision, UUID actor, ResultValues values) {
        UUID draft = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO ancillary_result_drafts(
                            order_id, draft_id, expected_revision, reported_by_user_id,
                            numeric_value, text_value, unit, attachment_id, correction_reason
                        ) VALUES (
                            :order, :draft, :revision, :actor, :numeric, :text, :unit,
                            :attachment, :reason
                        ) ON CONFLICT (order_id) DO UPDATE SET
                            draft_id = EXCLUDED.draft_id,
                            expected_revision = EXCLUDED.expected_revision,
                            reported_by_user_id = EXCLUDED.reported_by_user_id,
                            reported_at = EXCLUDED.reported_at,
                            numeric_value = EXCLUDED.numeric_value,
                            text_value = EXCLUDED.text_value,
                            unit = EXCLUDED.unit,
                            attachment_id = EXCLUDED.attachment_id,
                            correction_reason = EXCLUDED.correction_reason
                        """)
                .param("order", order)
                .param("draft", draft)
                .param("revision", expectedRevision)
                .param("actor", actor)
                .param("numeric", values.numericValue())
                .param("text", values.text())
                .param("unit", values.unit())
                .param("attachment", values.attachmentId())
                .param("reason", values.correctionReason())
                .update();

        return draft(order).orElseThrow();
    }

    public void publish(UUID order, UUID verifier, UUID audit) {
        jdbc.sql("""
                        INSERT INTO ancillary_result_revisions (
                            order_id, component_code, revision, replaces_revision,
                            reported_by_user_id, verified_by_user_id, observed_at, reported_at,
                            verified_at, numeric_value, text_value, unit, attachment_id,
                            correction_reason, audit_id
                        )
                        SELECT draft.order_id, 'RESULT', draft.expected_revision + 1,
                            NULLIF(draft.expected_revision, 0), draft.reported_by_user_id,
                            :verifier, work.performed_at, draft.reported_at,
                            greatest(clock_timestamp(), draft.reported_at), draft.numeric_value,
                            draft.text_value, draft.unit, draft.attachment_id,
                            draft.correction_reason, :audit
                        FROM ancillary_result_drafts draft
                        JOIN ancillary_performances work ON work.order_id = draft.order_id
                        WHERE draft.order_id = :order
                        """)
                .param("order", order)
                .param("verifier", verifier)
                .param("audit", audit)
                .update();

        jdbc.sql("DELETE FROM ancillary_result_drafts WHERE order_id = :order")
                .param("order", order)
                .update();
    }

    private static ResultValues values(ResultSet row) throws SQLException {
        return new ResultValues(
                row.getBigDecimal("numeric_value"),
                row.getString("text_value"),
                row.getString("unit"),
                row.getObject("attachment_id", UUID.class),
                row.getString("correction_reason")
        );
    }
}
