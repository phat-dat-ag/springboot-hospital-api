package com.hospitalmanagement.hospital.outpatient.pharmacy;

import com.hospitalmanagement.hospital.outpatient.prescription.PrescriptionDtos.Medication;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class PharmacyDtos {
    private PharmacyDtos() {
    }

    public record SettledVisitSummary(
            UUID visitId,

            LocalDate registrationDate,

            long receptionNumber,

            Instant settledAt
    ) {
    }

    public record SettledVisitPage(
            List<SettledVisitSummary> items,

            UUID nextCursor
    ) {
    }

    public record ConfirmPurchase(
            @NotNull
            UUID requestId,

            @NotBlank
            @Pattern(regexp = "[0-9a-f]{64}")
            String reviewToken
    ) {
        @JsonAnySetter
        public void rejectUnknownField(String field, Object value) {
            throw new IllegalArgumentException("Unsupported pharmacy purchase field");
        }
    }

    public record ConfigureProduct(
            @NotBlank
            @Size(max = 40)
            String stockUnit,

            @NotNull
            @PositiveOrZero
            Long unitPriceVnd
    ) {
    }

    public record ReceiveStock(
            @NotNull
            UUID requestId,

            @NotBlank
            @Size(max = 80)
            String lotNumber,

            @NotNull
            LocalDate expiresOn,

            @NotNull
            @Positive
            @Digits(integer = 9, fraction = 3)
            BigDecimal quantity
    ) {
    }

    public record ProductPrice(
            UUID medicationId,

            String stockUnit,

            long unitPriceVnd,

            long priceRevision
    ) {
    }

    public record StockReceipt(
            UUID id,

            UUID medicationId,

            UUID lotId,

            String lotNumber,

            LocalDate expiresOn,

            BigDecimal quantity,

            UUID receivedBy,

            Instant receivedAt
    ) {
    }

    public record PrescribedLine(
            UUID itemId,

            int itemNumber,

            Medication medication,

            BigDecimal quantity,

            String quantityUnit
    ) {
    }

    public record PharmacyPrescription(
            UUID prescriptionId,

            String prescriptionNumber,

            UUID encounterId,

            UUID roomId,

            String roomCode,

            String roomName,

            Instant signedAt,

            String purchaseStatus,

            UUID saleId,

            List<PrescribedLine> items
    ) {
    }

    public record PrescriptionPage(
            List<PharmacyPrescription> items,

            UUID nextCursor
    ) {
    }

    public record PricedLine(
            PrescribedLine item,

            Long unitPriceVnd,

            BigDecimal lineTotalVnd
    ) {
    }

    public record ItemIssue(
            UUID itemId,

            String code,

            String message
    ) {
    }

    public record PurchaseReview(
            UUID visitId,

            PharmacyPrescription prescription,

            List<PricedLine> prices,

            BigDecimal totalVnd,

            List<ItemIssue> blockers,

            boolean canPurchase,

            String reviewToken
    ) {
    }

    public record SaleReceipt(
            UUID saleId,

            UUID visitId,

            UUID prescriptionId,

            String prescriptionNumber,

            UUID encounterId,

            UUID roomId,

            String roomCode,

            UUID dispensedBy,

            Instant completedAt,

            long paidVnd,

            String paymentReference,

            List<PricedLine> items
    ) {
    }
}
