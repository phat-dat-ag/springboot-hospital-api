package com.hospitalmanagement.hospital.patient.portal;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class PatientPortalDtos {
    private PatientPortalDtos() {
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Profile(
            String familyName,

            String givenName,

            LocalDate dateOfBirth,

            String sexAtBirth
    ) {
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Visit(
            UUID visitId,

            LocalDate visitDate,

            String status,

            String clinicalOutcome
    ) {
    }

    public record History(
            List<Visit> items,

            boolean hasNext
    ) {
    }

    public record Room(
            String name,

            String status
    ) {
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Summary(
            Visit visit,

            List<Room> rooms,

            String signedConclusion
    ) {
    }
}
