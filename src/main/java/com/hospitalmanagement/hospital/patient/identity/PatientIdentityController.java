package com.hospitalmanagement.hospital.patient.identity;

import com.hospitalmanagement.hospital.common.controller.BaseController;
import com.hospitalmanagement.hospital.common.response.APIResponse;
import com.hospitalmanagement.hospital.config.OpenApiConfig;
import com.hospitalmanagement.hospital.encounter.service.EncounterAccess;
import com.hospitalmanagement.hospital.patient.dto.response.PatientDemographicsResponse;
import com.hospitalmanagement.hospital.patient.dto.response.PatientRegistrationResponse;
import com.hospitalmanagement.hospital.patient.identity.PatientIdentityDtos.Identifiers;
import com.hospitalmanagement.hospital.patient.identity.PatientIdentityDtos.Lookup;
import com.hospitalmanagement.hospital.patient.identity.PatientIdentityDtos.Register;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/hospital")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RequiredArgsConstructor
public class PatientIdentityController extends BaseController {
    private static final String RECEPTION = "/outpatient/reception/tickets/{ticketId}";

    private final PatientIdentityService patientIdentityService;

    @PostMapping(RECEPTION + "/patient-lookup")
    public ResponseEntity<@NonNull APIResponse<PatientDemographicsResponse>> lookup(
            @PathVariable
            UUID ticketId,

            @Valid
            @RequestBody
            Lookup request,

            JwtAuthenticationToken authentication
    ) {
        var patient = patientIdentityService.lookup(
                ticketId, request, EncounterAccess.actorId(authentication)
        );

        return success(
                patient,
                ResponseEntity.ok().cacheControl(CacheControl.noStore())
        );
    }

    @PostMapping(RECEPTION + "/patient")
    public ResponseEntity<@NonNull APIResponse<PatientRegistrationResponse>> register(
            @PathVariable
            UUID ticketId,

            @Valid
            @RequestBody
            Register request,

            JwtAuthenticationToken authentication
    ) {
        var patient = patientIdentityService.register(
                ticketId,
                request,
                EncounterAccess.actorId(authentication)
        );

        return success(
                patient,
                ResponseEntity.status(HttpStatus.CREATED)
                        .cacheControl(CacheControl.noStore())
        );
    }

    @PatchMapping("/patients/{patientId}/identifiers")
    public ResponseEntity<@NonNull Void> update(
            @PathVariable
            UUID patientId,

            @Valid
            @RequestBody
            Identifiers request,

            JwtAuthenticationToken authentication
    ) {
        patientIdentityService.update(
                patientId,
                request,
                EncounterAccess.actorId(authentication)
        );

        return ResponseEntity.noContent().build();
    }
}
