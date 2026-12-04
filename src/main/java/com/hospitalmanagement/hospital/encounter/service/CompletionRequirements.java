package com.hospitalmanagement.hospital.encounter.service;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.encounter.repository.MedicalEncounterRepository;

import java.time.Instant;
import java.util.UUID;

public final class CompletionRequirements {
    private CompletionRequirements() {
    }

    public static void require(
            MedicalEncounterRepository encounters,
            UUID id,
            Instant startedAt,
            String conclusion,
            Instant now
    ) {
        if (startedAt == null || now.isBefore(startedAt)) {
            throw new BusinessException(ErrorCode.ENCOUNTER_START_REQUIRED);
        }

        if (!encounters.hasSignedAssessment(id)) {
            throw new BusinessException(ErrorCode.ENCOUNTER_SIGNED_ASSESSMENT_REQUIRED);
        }

        if (encounters.countActivePrimaryDiagnoses(id) != 1) {
            throw new BusinessException(ErrorCode.ENCOUNTER_PRIMARY_DIAGNOSIS_REQUIRED);
        }

        if (conclusion == null || conclusion.codePoints().noneMatch(
                point -> !Character.isWhitespace(point) && !Character.isSpaceChar(point)
        )) {
            throw new BusinessException(ErrorCode.ENCOUNTER_CONCLUSION_REQUIRED);
        }
    }
}
