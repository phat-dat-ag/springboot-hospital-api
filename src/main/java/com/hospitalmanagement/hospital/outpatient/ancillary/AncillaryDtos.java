package com.hospitalmanagement.hospital.outpatient.ancillary;

import com.fasterxml.jackson.annotation.JsonInclude;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class AncillaryDtos {
    private AncillaryDtos() {
    }

    public record ServiceGrant(
            UUID serviceId,

            String code,

            String name,

            boolean canVerify
    ) {
    }

    public record CatalogService(
            UUID id,

            String code,

            String name,

            String kind,

            long priceVnd,

            Long estimatedBhytPatientPayVnd,

            UUID tariffId,

            Integer bhytCoverageBasisPoints,

            String tariffCoverageReference
    ) {
    }

    public record CreateOrder(
            @NotNull
            UUID serviceId,
            @NotBlank
            @Size(max = 2000)
            String clinicalRequest,
            @NotNull
            Boolean required
    ) {
    }

    public record Order(
            UUID id,
            UUID visitId,
            UUID encounterId,
            UUID orderingDoctorId,
            CatalogService service,
            boolean required,
            String status,
            String stage,
            long priceVnd,
            Long estimatedPatientPayVnd,
            Long confirmedPatientPayVnd,
            UUID authorizationId,
            Instant orderedAt,

            Instant workStartedAt,

            Instant performedAt,
            Instant resolvedAt
    ) {
    }

    public record WorkItem(
            Order order,

            String clinicalRequest,

            @JsonInclude(JsonInclude.Include.NON_NULL)
            OperatorContext operator
    ) {
        public WorkItem(Order order, String clinicalRequest) {
            this(order, clinicalRequest, null);
        }
    }

    public record OperatorContext(
            boolean assignedPerformer,

            boolean roomDeparted
    ) {
    }

    public record Coverage(
            @NotNull
            @PositiveOrZero
            Long patientPayVnd,
            @NotBlank
            @Size(max = 128)
            String reference
    ) {
    }

    public record Approve(
            @NotNull
            @PositiveOrZero
            Long expectedRevision,
            @NotEmpty
            @Size(max = 50)
            List<@NotNull UUID> orderIds,
            @NotNull
            @PositiveOrZero
            Long receivedVnd,
            @Size(max = 50)
            Map<UUID, @NotNull @Valid Coverage> coverage,

            @Size(max = 500)
            String cashierExplanation,

            Boolean deferToSettlement
    ) {
    }

    public record ApprovedOrder(
            UUID orderId,
            long patientPayVnd,
            String coverageReference
    ) {
    }

    public record Authorization(
            UUID id,

            UUID visitId,

            UUID cashierId,

            String decision,

            UUID paymentId,

            Long receivedVnd,

            Instant authorizedAt,

            List<ApprovedOrder> orders,

            String cashierExplanation,

            boolean deferToSettlement
    ) {
    }

    public record DepositRequest(
            @NotNull
            UUID requestId,

            @NotNull
            @PositiveOrZero
            Long expectedRevision,

            @NotNull
            @Positive
            Long receivedVnd,

            @NotBlank
            @Size(max = 500)
            String reason
    ) {
    }

    public record Deposit(
            UUID id,

            UUID visitId,

            UUID cashierId,

            long receivedVnd,

            String kind,

            String reason,

            Instant postedAt
    ) {
    }

    public record Balance(
            BigDecimal examinationFeesVnd,

            BigDecimal depositsVnd,

            BigDecimal topUpsVnd,

            BigDecimal committedNotPerformedVnd,

            BigDecimal performedPatientPayVnd,

            BigDecimal availableVnd,

            BigDecimal knownProposedPatientPayVnd,

            long unknownProposedOrderCount
    ) {
    }

    public record CashierView(
            UUID visitId,
            String paymentCategory,
            long revision,
            Balance balance,
            List<Order> orders
    ) {
    }

    public record Cancel(
            @NotBlank
            @Size(max = 500)
            String reason
    ) {
    }

    public record EnterResult(
            @NotNull
            @PositiveOrZero
            Integer expectedRevision,
            UUID expectedDraftId,
            @Digits(integer = 14, fraction = 6)
            BigDecimal numericValue,
            @Size(max = 4000)
            String text,
            @Size(max = 40)
            String unit,
            UUID attachmentId,
            @Size(max = 500)
            String correctionReason
    ) {
    }

    public record Verify(
            @NotNull
            UUID draftId
    ) {
    }

    public record ResultValues(
            BigDecimal numericValue,
            String text,
            String unit,
            UUID attachmentId,
            String correctionReason
    ) {
    }

    public record Draft(
            UUID id,
            int expectedRevision,
            UUID reportedBy,
            Instant reportedAt,
            ResultValues values
    ) {
    }

    public record VerifiedResult(
            UUID id,
            int revision,
            Integer replacesRevision,
            UUID reportedBy,
            Instant reportedAt,
            UUID verifiedBy,
            Instant verifiedAt,
            UUID auditId,
            ResultValues values
    ) {
    }

    public record Results(
            UUID orderId,
            Draft draft,
            VerifiedResult current,
            List<VerifiedResult> history
    ) {
    }
}
