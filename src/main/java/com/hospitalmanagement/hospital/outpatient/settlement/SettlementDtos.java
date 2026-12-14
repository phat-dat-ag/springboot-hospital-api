package com.hospitalmanagement.hospital.outpatient.settlement;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.hospitalmanagement.hospital.outpatient.finalization.FinalizationDtos.Blocker;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class SettlementDtos {
    private SettlementDtos() {
    }

    public enum CashierAction {
        REVIEW_EXAMINATION_PAYMENT,
        REVIEW_ANCILLARY_FINANCE,
        REVIEW_SETTLEMENT,
        READ_RECORDED_SETTLEMENT
    }

    public record CashierVisitSummary(
            UUID visitId,

            LocalDate registrationDate,

            long receptionNumber,

            List<CashierAction> actions,

            Instant settledAt
    ) {
    }

    public record CashierVisitPage(
            List<CashierVisitSummary> items,

            UUID nextCursor
    ) {
    }

    public record ConfirmSettlement(
            @NotNull
            UUID requestId,

            @NotNull
            @Pattern(regexp = "[0-9a-f]{64}")
            String reviewToken,

            @Size(max = 500)
            String administrativeReason,

            Boolean movementConfirmed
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
        public boolean hasDeparture() {
            return allocations.stream().anyMatch(room ->
                    "left_during_care".equals(room.status()));
        }

        public boolean requiresMovementConfirmation() {
            return hasDeparture() && balanceVnd.signum() != 0;
        }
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
        @JsonProperty("movementConfirmationRequired")
        public boolean movementConfirmationRequired() {
            return settlement == null && breakdown.requiresMovementConfirmation();
        }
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
