package com.hospitalmanagement.hospital.outpatient.settlement;

import com.hospitalmanagement.hospital.outpatient.finalization.FinalizationDtos.Blocker;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class SettlementDtos {
    private SettlementDtos() {
    }

    public record ConfirmSettlement(
            @NotNull
            UUID requestId,

            @NotNull
            @Pattern(regexp = "[0-9a-f]{64}")
            String reviewToken,

            @Size(max = 500)
            String administrativeReason
    ) {
    }

    public record Allocation(
            UUID encounterId,

            UUID roomId,

            UUID movementId,

            String status,

            boolean careStarted,

            BigDecimal collectedVnd,

            BigDecimal refundableVnd
    ) {
    }

    public record Breakdown(
            BigDecimal examinationPaidVnd,

            List<Allocation> allocations,

            BigDecimal examinationRefundVnd,

            BigDecimal ancillaryPatientChargesVnd,

            BigDecimal bhytCoveredVnd,

            BigDecimal ancillaryDepositsVnd,

            BigDecimal balanceVnd
    ) {
    }

    public record SettlementReview(
            UUID visitId,

            String status,

            String closureType,

            UUID responsibleEncounterId,

            UUID responsibleDoctorId,

            String reviewToken,

            List<Blocker> blockers,

            Breakdown breakdown,

            Outcome settlement
    ) {
    }

    public record Outcome(
            UUID visitId,

            UUID cashierId,

            Instant settledAt,

            String closureType,

            String administrativeReason,

            UUID movementId,

            String movementKind,

            BigDecimal balanceVnd,

            Breakdown breakdown
    ) {
    }
}
