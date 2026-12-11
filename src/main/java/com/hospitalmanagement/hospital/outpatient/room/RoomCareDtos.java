package com.hospitalmanagement.hospital.outpatient.room;

import com.fasterxml.jackson.annotation.JsonInclude;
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

    public record DepartRoom(
            @NotBlank
            @Size(max = 500)
            String reason,

            @NotBlank
            @Size(max = 4000)
            String clinicalNote
    ) {
    }

    public record PauseRoom(
            @NotNull
            @Size(min = 1, max = 50)
            List<@NotNull UUID> orderIds
    ) {
    }

    public record ResumeRoom(
            @NotNull
            @Size(max = 50)
            List<@NotNull UUID> acknowledgedCancelledOrderIds
    ) {
    }

    public record AwaitedResults(
            List<UUID> orderIds,

            List<UUID> pendingOrderIds,

            List<UUID> cancelledOrderIds,

            boolean readyToResume
    ) {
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
            Instant resolvedAt,
            AwaitedResults awaitedResults,

            @JsonInclude(JsonInclude.Include.NON_NULL)
            String patientName
    ) {
    }

    public record VisitProgress(
            UUID visitId,
            List<RoomProgress> rooms
    ) {
    }

    public record AssignedRoomPage(
            List<RoomProgress> items,

            UUID nextCursor
    ) {
    }
}
