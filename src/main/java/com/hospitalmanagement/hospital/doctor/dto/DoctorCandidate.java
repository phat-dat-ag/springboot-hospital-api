package com.hospitalmanagement.hospital.doctor.dto;

import java.util.UUID;

public record DoctorCandidate(
        UUID id,
        UUID accountId,
        String displayName,
        String specialty
) {
}
