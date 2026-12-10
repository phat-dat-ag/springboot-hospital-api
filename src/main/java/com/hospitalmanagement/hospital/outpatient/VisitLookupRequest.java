package com.hospitalmanagement.hospital.outpatient;

import com.hospitalmanagement.hospital.patient.identity.PatientIdentityDtos.IdentifierDeserializer;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.annotation.JsonDeserialize;

import java.util.UUID;

public record VisitLookupRequest(
        @NotBlank
        @Size(max = 40)
        @Pattern(regexp = "[^\\x00]+")
        @JsonDeserialize(using = IdentifierDeserializer.class)
        String medicalRecordNumber,

        UUID after,

        @Min(1)
        @Max(50)
        Integer size
) {
    public VisitLookupRequest {
        size = size == null ? 20 : size;
    }
}
