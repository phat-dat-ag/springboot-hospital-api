package com.hospitalmanagement.hospital.outpatient.scheduling;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class SchedulingDtos {
    private SchedulingDtos() {
    }

    public record PageRequest(
            @Min(0)
            @Schema(defaultValue = "0")
            Long offset,

            @Min(1)
            @Max(100)
            @Schema(defaultValue = "20")
            Integer size
    ) {
        public PageRequest {
            offset = offset == null ? 0L : offset;
            size = size == null ? 20 : size;
        }

        public <T> Page<T> result(List<T> rows) {
            if (rows.size() <= size) {
                return new Page<>(rows, null);
            }

            return new Page<>(List.copyOf(rows.subList(0, size)), offset + size);
        }
    }

    public record Page<T>(
            List<T> items,

            Long nextOffset
    ) {
    }

    public record CatalogEntry(
            UUID id,

            String code,

            String name
    ) {
    }

    public record CatalogInput(
            @NotBlank
            @Size(max = 40)
            String code,

            @NotBlank
            @Size(max = 150)
            String name
    ) {
    }

    public record DepartmentAssignment(
            @NotNull
            UUID departmentId
    ) {
    }

    public record RoomDepartment(
            UUID id,

            String code,

            String name,

            UUID departmentId
    ) {
    }

    public record DoctorSummary(
            UUID id,

            String givenName,

            String familyName
    ) {
    }

    public record ScheduleInput(
            @NotNull
            UUID doctorId,

            @NotNull
            UUID roomId,

            @NotNull
            UUID shiftId,

            @NotNull
            LocalDate date
    ) {
    }

    public record Schedule(
            UUID id,

            UUID doctorId,

            UUID roomId,

            UUID shiftId,

            LocalDate date
    ) {
    }
}
