package com.hospitalmanagement.hospital.outpatient;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class OutpatientAuditRepository {
    private final JdbcClient jdbcClient;

    public void recordCreation(UUID actor, UUID patient, String entityType, UUID entityId, String reason) {
        audit(actor, patient, entityType, entityId, reason, "create");
    }

    public void recordUpdate(UUID actor, UUID patient, String entityType, UUID entityId, String reason) {
        audit(actor, patient, entityType, entityId, reason, "update");
    }

    public void recordSignature(
            UUID actor, UUID patient, String entityType, UUID entityId, String reason
    ) {
        audit(actor, patient, entityType, entityId, reason, "sign");
    }

    public void recordRead(UUID actor, UUID patient, String entityType, UUID entityId, String purpose) {
        jdbcClient.sql("""
                        INSERT INTO medical_record_access_logs (
                            patient_id, actor_user_id, actor_type, operation, entity_type,
                            entity_id, purpose_code, outcome
                        ) VALUES (:patient, :actor, 'user', 'view', :entity, :id, :purpose, 'allowed')
                        """)
                .param("patient", patient)
                .param("actor", actor)
                .param("entity", entityType)
                .param("id", entityId)
                .param("purpose", purpose)
                .update();
    }

    private void audit(
            UUID actor,
            UUID patient,
            String entityType,
            UUID entityId,
            String reason,
            String operation
    ) {
        jdbcClient.sql("""
                        INSERT INTO clinical_audit_logs (
                            patient_id, actor_user_id, actor_type, operation, entity_type,
                            entity_id, reason_code
                        )
                        VALUES (:patient, :actor, 'user', :operation, :entity, :id, :reason)
                        """)
                .param("patient", patient)
                .param("actor", actor)
                .param("operation", operation)
                .param("entity", entityType)
                .param("id", entityId)
                .param("reason", reason)
                .update();
    }
}
