package com.hospitalmanagement.hospital.outpatient.access;

import com.hospitalmanagement.hospital.common.controller.BaseController;
import com.hospitalmanagement.hospital.common.response.APIResponse;
import com.hospitalmanagement.hospital.config.OpenApiConfig;
import com.hospitalmanagement.hospital.outpatient.access.AdminAccessDtos.Access;
import com.hospitalmanagement.hospital.outpatient.access.AdminAccessDtos.Grant;
import com.hospitalmanagement.hospital.outpatient.access.AdminAccessDtos.LinkDoctor;
import com.hospitalmanagement.hospital.outpatient.access.AdminAccessDtos.OptionKind;
import com.hospitalmanagement.hospital.outpatient.access.AdminAccessDtos.Options;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/hospital/admin")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RequiredArgsConstructor
public class AdminAccessController extends BaseController {
    private final AdminAccessService adminAccessService;

    @GetMapping("/accounts/{accountId}/access")
    public ResponseEntity<@NonNull APIResponse<Access>> access(
            @PathVariable
            UUID accountId,

            JwtAuthenticationToken authentication
    ) {
        return success(adminAccessService.access(accountId, authentication), privateResponse());
    }

    @GetMapping("/access-options")
    public ResponseEntity<@NonNull APIResponse<Options>> options(
            @RequestParam
            OptionKind kind,

            @RequestParam(required = false)
            UUID after,

            JwtAuthenticationToken authentication
    ) {
        return success(adminAccessService.options(kind, after, authentication), privateResponse());
    }

    @PostMapping("/accounts/{accountId}/assignments")
    public ResponseEntity<@NonNull APIResponse<Access>> grant(
            @PathVariable
            UUID accountId,

            @Valid
            @RequestBody
            Grant grant,

            JwtAuthenticationToken authentication
    ) {
        return success(adminAccessService.grant(accountId, grant, authentication), privateResponse());
    }

    @DeleteMapping("/accounts/{accountId}/assignments/{assignmentId}")
    public ResponseEntity<@NonNull APIResponse<Access>> revoke(
            @PathVariable
            UUID accountId,

            @PathVariable
            UUID assignmentId,

            JwtAuthenticationToken authentication
    ) {
        return success(
                adminAccessService.revoke(accountId, assignmentId, authentication),
                privateResponse()
        );
    }

    @PutMapping("/accounts/{accountId}/doctor-profile")
    public ResponseEntity<@NonNull APIResponse<Access>> linkDoctor(
            @PathVariable
            UUID accountId,

            @Valid
            @RequestBody
            LinkDoctor link,

            JwtAuthenticationToken authentication
    ) {
        return success(
                adminAccessService.linkDoctor(accountId, link.doctorId(), authentication),
                privateResponse()
        );
    }

    private ResponseEntity.BodyBuilder privateResponse() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore());
    }
}
