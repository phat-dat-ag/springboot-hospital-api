package com.hospitalmanagement.hospital.outpatient.finalization;

import com.hospitalmanagement.hospital.outpatient.prescription.PrescriptionDtos.Item;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class FinalizationDtos {
    private FinalizationDtos() {
    }

    public record Confirm(
            @NotNull
            UUID requestId,

            @NotNull
            @Pattern(regexp = "[0-9a-f]{64}")
            String reviewToken,

            @NotBlank
            @Size(max = 8000)
            String conclusion
    ) {
    }

    public record RoomOutcome(
            UUID encounterId,

            UUID roomId,

            String roomCode,

            String roomName,

            UUID doctorId,

            String status,

            Instant resolvedAt,

            UUID resolvedBy,

            String skipReason,

            Long resolutionRevision
    ) {
        public RoomOutcome withoutClinicalText() {
            return new RoomOutcome(encounterId, roomId, roomCode, roomName, doctorId, status,
                    resolvedAt, resolvedBy, null, resolutionRevision);
        }

        public boolean resolved() {
            return "completed".equals(status) || "skipped".equals(status);
        }
    }

    public record SignedPrescription(
            UUID id,

            String number,

            UUID prescriberId,

            UUID signedBy,

            Instant signedAt,

            UUID supersedesId,

            List<Item> items
    ) {
    }

    public record VerifiedEvidence(
            UUID id,

            UUID orderId,

            String source,

            String componentCode,

            int revision,

            UUID reportedBy,

            UUID verifiedBy,

            Instant verifiedAt,

            BigDecimal numericValue,

            String text,

            String unit,

            UUID attachmentId,

            UUID auditId
    ) {
    }

    public record RoomClinical(
            UUID encounterId,

            String conclusion,

            List<UUID> signedNoteIds,

            List<UUID> activeDiagnosisIds,

            List<SignedPrescription> prescriptions,

            List<VerifiedEvidence> verifiedResults
    ) {
    }

    public record Evidence(
            List<RoomOutcome> rooms,

            List<RoomClinical> clinical
    ) {
    }

    public record Blocker(
            String code,

            UUID resourceId,

            String action
    ) {
        public Blocker(String code, UUID resourceId) {
            this(code, resourceId, null);
        }
    }

    public record Review(
            UUID visitId,

            UUID responsibleEncounterId,

            UUID responsibleDoctorId,

            boolean finalized,

            boolean canFinalize,

            String reviewToken,

            List<Blocker> blockers,

            Evidence evidence
    ) {
    }

    public record FinalizedVisit(
            UUID visitId,

            UUID responsibleEncounterId,

            UUID physicianId,

            UUID signedBy,

            Instant signedAt,

            String conclusion,

            Evidence evidence
    ) {
    }
}
