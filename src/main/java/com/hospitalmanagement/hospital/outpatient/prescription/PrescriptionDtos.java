package com.hospitalmanagement.hospital.outpatient.prescription;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class PrescriptionDtos {
    private PrescriptionDtos() {
    }

    public record Medication(
            UUID id,

            String code,

            String genericName,

            String brandName,

            String dosageForm,

            String strength
    ) {
    }

    public record ItemInput(
            @NotNull
            UUID medicationId,

            @NotBlank
            @Size(max = 500)
            String dosage,

            @NotBlank
            @Size(max = 80)
            String administrationRoute,

            @NotBlank
            @Size(max = 500)
            String frequency,

            @Positive
            Integer durationDays,

            LocalDate startsOn,

            LocalDate endsOn,

            @NotNull
            @Positive
            @Digits(integer = 9, fraction = 3)
            BigDecimal quantity,

            @NotBlank
            @Size(max = 40)
            String quantityUnit,

            @Size(max = 2000)
            String instructions,

            Boolean asNeeded
    ) {
    }

    public record Create(
            @NotNull
            UUID requestId,

            @NotNull
            @Size(max = 30)
            List<@NotNull @Valid ItemInput> items
    ) {
    }

    public record Edit(
            @NotNull
            @PositiveOrZero
            Integer expectedRevision,

            @NotNull
            @Size(max = 30)
            List<@NotNull @Valid ItemInput> items
    ) {
    }

    public record Sign(
            @NotNull
            @PositiveOrZero
            Integer expectedRevision
    ) {
    }

    public record Discard(
            @NotNull
            @PositiveOrZero
            Integer expectedRevision,

            @NotBlank
            @Size(max = 500)
            String reason
    ) {
    }

    public record Replace(
            @NotNull
            UUID requestId,

            @NotBlank
            @Size(max = 500)
            String reason,

            @NotNull
            @Size(min = 1, max = 30)
            List<@NotNull @Valid ItemInput> items
    ) {
    }

    public record Item(
            UUID id,

            int number,

            Medication medication,

            String dosage,

            String administrationRoute,

            String frequency,

            Integer durationDays,

            LocalDate startsOn,

            LocalDate endsOn,

            BigDecimal quantity,

            String quantityUnit,

            String instructions,

            boolean asNeeded
    ) {
    }

    public record Prescription(
            UUID id,

            String number,

            UUID encounterId,

            UUID prescriberId,

            String status,

            int revision,

            UUID signedBy,

            Instant signedAt,

            UUID supersedesId,

            String reason,

            List<Item> items
    ) {
    }
}
