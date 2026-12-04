package com.hospitalmanagement.hospital.outpatient.room;

import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.Room;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class RoomCareDtos {
    private RoomCareDtos() {
    }

    public enum RoomAction {
        ARRIVE, START, COMPLETE, SKIP
    }

    public record CallRoom(
            @NotNull
            UUID requestId
    ) {
    }

    public record AssignDoctor(
            @NotNull
            UUID doctorId,
            @NotNull
            Instant expectedUpdatedAt
    ) {
    }

    public record SkipRoom(
            @NotBlank
            @Size(max = 500)
            String reason
    ) {
    }

    public record RoomTicket(
            UUID id,
            UUID visitId,
            UUID encounterId,
            UUID roomId,
            LocalDate clinicDate,
            long number,
            String status,
            Instant changedAt
    ) {
    }

    public record QueuePage(
            List<RoomTicket> items,
            Long nextCursor
    ) {
    }

    public record RoomProgress(
            UUID encounterId,
            Room room,
            RoomTicket ticket,
            UUID doctorId,
            String status,
            Instant updatedAt,
            Instant startedAt,
            Instant resolvedAt
    ) {
    }

    public record VisitProgress(
            UUID visitId,
            List<RoomProgress> rooms
    ) {
    }
}
