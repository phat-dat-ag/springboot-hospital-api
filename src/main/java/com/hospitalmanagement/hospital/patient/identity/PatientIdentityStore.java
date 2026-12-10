package com.hospitalmanagement.hospital.patient.identity;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.patient.identity.PatientIdentityDtos.Identifiers;
import com.hospitalmanagement.hospital.patient.identity.PatientIdentityDtos.Lookup;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Types;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class PatientIdentityStore {
    private final JdbcClient jdbcClient;

    public UUID findActivePatient(Lookup request) {
        String column = switch (request.type()) {
            case CCCD -> "citizen_id_number";
            case BHYT -> "health_insurance_number";
            case MRN -> "medical_record_number";
        };

        return jdbcClient.sql("""
                        SELECT id FROM patients WHERE deleted_at IS NULL AND %s = :value
                        """.formatted(column)
                )
                .param("value", request.value())
                .query(UUID.class)
                .optional()
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
    }

    public void updateIdentifiers(UUID patientId, Identifiers identifiers) {
        String result = jdbcClient.sql("""
                        SELECT update_patient_reception_identifiers(:patient, :cccd, :bhyt)
                        """)
                .param("patient", patientId)
                .param("cccd", identifiers.cccd(), Types.VARCHAR)
                .param("bhyt", identifiers.bhyt(), Types.VARCHAR)
                .query(String.class)
                .single();

        switch (result) {
            case "updated" -> {
                return;
            }
            case "not_found" -> throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
            case "uq_patient_citizen_id" -> throw new BusinessException(ErrorCode.PATIENT_CCCD_CONFLICT);
            case "uq_patient_health_insurance" -> throw new BusinessException(ErrorCode.PATIENT_BHYT_CONFLICT);
            default -> throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
        }
    }
}
