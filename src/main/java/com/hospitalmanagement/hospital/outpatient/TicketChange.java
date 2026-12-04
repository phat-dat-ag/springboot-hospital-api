package com.hospitalmanagement.hospital.outpatient;

import jakarta.validation.constraints.NotNull;
import java.time.Instant;

public record TicketChange(
        @NotNull
        Instant expectedChangedAt
) {
}
