package com.hospitalmanagement.hospital.outpatient;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public final class IntakeDtos {
    public static final int MAX_ROOMS = 50;
    public static final int MAX_PAGE_SIZE = 100;

    private IntakeDtos() {
    }

    public enum ReceptionQueue {
        BHYT, NON_BHYT, PRIORITY;

        String databaseValue() {
            return name().toLowerCase(Locale.ROOT);
        }

        boolean accepts(PaymentCategory category) {
            return this == PRIORITY
                    || (this == BHYT && category == PaymentCategory.BHYT)
                    || (this == NON_BHYT && category == PaymentCategory.SERVICE);
        }
    }

    public enum PaymentCategory {
        BHYT, SERVICE;

        String databaseValue() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public enum PaymentMethod {
        CASH, NO_AMOUNT_DUE;

        String databaseValue() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public record TicketCommand(
            @NotNull
            UUID requestId,
            @NotNull
            ReceptionQueue queue
    ) {
    }

    public record Ticket(
            UUID id,
            ReceptionQueue queue,
            LocalDate clinicDate,
            long number,
            String status,
            Instant changedAt
    ) {
    }

    public record TicketPage(
            List<Ticket> items,
            Long nextCursor
    ) {
    }

    public record RegisterVisit(
            @NotNull
            UUID patientId,
            @NotNull
            PaymentCategory paymentCategory,
            @NotEmpty
            @Size(max = MAX_ROOMS)
            List<@NotNull UUID> roomIds
    ) {
    }

    public record ConfirmPayment(
            @NotNull
            @Pattern(regexp = "[0-9a-f]{64}")
            String quoteToken,
            @NotNull
            PaymentMethod method
    ) {
    }

    public record ScheduleRate(
            @NotNull
            PaymentCategory paymentCategory,
            @NotNull
            LocalDate effectiveFrom,
            @NotNull
            @PositiveOrZero
            Long unitPriceVnd
    ) {
    }

    public record Rate(
            UUID id,
            PaymentCategory paymentCategory,
            LocalDate effectiveFrom,
            long unitPriceVnd
    ) {
    }

    public record Room(
            UUID id,
            String code,
            String name
    ) {
    }

    public record RoomPage(
            List<Room> items,
            UUID nextCursor
    ) {
    }

    public record VisitRoom(
            UUID encounterId,
            Room room,
            long examinationPriceVnd,
            UUID ticketId,
            Long ticketNumber,
            LocalDate ticketDate,
            String ticketStatus
    ) {
    }

    public record Quote(
            UUID rateId,
            long unitPriceVnd,
            long amountVnd,
            String token
    ) {
    }

    public record Payment(
            UUID id,
            long amountVnd,
            PaymentMethod method,
            Instant postedAt
    ) {
    }

    public record Visit(
            UUID id,
            UUID receptionTicketId,
            LocalDate registrationDate,
            PaymentCategory paymentCategory,
            String intakeStatus,
            Quote quote,
            Payment payment,
            List<VisitRoom> rooms
    ) {
    }

    record WriteResult<T>(
            T data,
            boolean replay
    ) {
    }
}
