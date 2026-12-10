package com.hospitalmanagement.hospital.patient.identity;

import com.hospitalmanagement.hospital.patient.dto.request.ContactRequest;
import com.hospitalmanagement.hospital.patient.enums.SexAtBirth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Size;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

import java.time.LocalDate;
import java.util.List;

public final class PatientIdentityDtos {
    public static final int MAX_IDENTIFIER_LENGTH = 256;

    private PatientIdentityDtos() {
    }

    public enum IdentifierType {
        CCCD, BHYT, MRN
    }

    public record Lookup(
            @NotNull
            IdentifierType type,

            @NotBlank
            @Size(max = MAX_IDENTIFIER_LENGTH)
            @JsonDeserialize(using = IdentifierDeserializer.class)
            String value
    ) {
    }

    public record Identifiers(
            @Size(max = MAX_IDENTIFIER_LENGTH)
            @JsonDeserialize(using = IdentifierDeserializer.class)
            String cccd,

            @Size(max = MAX_IDENTIFIER_LENGTH)
            @JsonDeserialize(using = IdentifierDeserializer.class)
            String bhyt
    ) {
    }

    public record Register(
            @NotBlank
            @Size(max = 100)
            String givenName,

            @Size(max = 100)
            String familyName,

            @PastOrPresent
            LocalDate dateOfBirth,

            SexAtBirth sexAtBirth,

            @Size(max = 5)
            List<@NotNull @Valid ContactRequest> contacts,

            @Valid
            Identifiers identifiers
    ) {
    }

    public static class IdentifierDeserializer extends ValueDeserializer<String> {
        @Override
        public String deserialize(
                JsonParser parser,
                DeserializationContext context
        ) {
            if (!parser.hasToken(JsonToken.VALUE_STRING)) {
                return context.reportInputMismatch(
                        String.class,
                        "Identifier must be a JSON string"
                );
            }

            return parser.getString();
        }
    }
}
