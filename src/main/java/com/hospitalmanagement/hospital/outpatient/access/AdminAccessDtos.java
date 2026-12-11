package com.hospitalmanagement.hospital.outpatient.access;

import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.UUID;

public final class AdminAccessDtos {
    private AdminAccessDtos() {
    }

    public enum AssignmentKind {
        ROOM, CASHIER, PHARMACY, ANCILLARY
    }

    public enum OptionKind {
        ROOM, ANCILLARY, DOCTOR
    }

    public record Assignment(
            UUID id,

            AssignmentKind kind,

            Scope scope,

            boolean canVerify
    ) {
    }

    public record Scope(
            UUID id,

            String code,

            String name,

            boolean active
    ) {
    }

    public record Access(
            List<Assignment> assignments,

            Scope doctorProfile
    ) {
    }

    public record Options(
            List<Scope> items,

            UUID nextCursor
    ) {
    }

    public record Grant(
            @NotNull
            AssignmentKind kind,

            UUID scopeId,

            Boolean canVerify,

            UUID expectedAssignmentId
    ) {
        public Grant {
            canVerify = Boolean.TRUE.equals(canVerify);
        }
    }

    public record LinkDoctor(
            @NotNull
            UUID doctorId
    ) {
    }
}
