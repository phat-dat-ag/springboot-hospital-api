package com.hospitalmanagement.hospital.patient.portal;

import com.hospitalmanagement.hospital.common.controller.BaseController;
import com.hospitalmanagement.hospital.common.response.APIResponse;
import com.hospitalmanagement.hospital.config.OpenApiConfig;
import com.hospitalmanagement.hospital.patient.portal.PatientPortalDtos.History;
import com.hospitalmanagement.hospital.patient.portal.PatientPortalDtos.Profile;
import com.hospitalmanagement.hospital.patient.portal.PatientPortalDtos.Summary;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/hospital/patient-portal")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RequiredArgsConstructor
public class PatientPortalController extends BaseController {
    private final PatientPortalService patientPortalService;

    @GetMapping("/profile")
    public ResponseEntity<@NonNull APIResponse<Profile>> profile(
            JwtAuthenticationToken authentication
    ) {
        return success(
                patientPortalService.profile(authentication),
                privateResponse()
        );
    }

    @GetMapping("/visits")
    public ResponseEntity<@NonNull APIResponse<History>> history(
            @RequestParam(defaultValue = "0")
            int page,

            @RequestParam(defaultValue = "10")
            int size,

            JwtAuthenticationToken authentication
    ) {
        return success(
                patientPortalService.history(authentication, page, size),
                privateResponse()
        );
    }

    @GetMapping("/visits/{visitId}")
    public ResponseEntity<@NonNull APIResponse<Summary>> summary(
            @PathVariable
            UUID visitId,

            JwtAuthenticationToken authentication
    ) {
        return success(
                patientPortalService.summary(authentication, visitId),
                privateResponse()
        );
    }

    private static ResponseEntity.BodyBuilder privateResponse() {
        return ResponseEntity.ok().cacheControl(
                CacheControl.noStore().cachePrivate()
        );
    }
}
