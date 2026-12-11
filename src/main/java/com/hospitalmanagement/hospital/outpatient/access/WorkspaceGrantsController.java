package com.hospitalmanagement.hospital.outpatient.access;

import com.hospitalmanagement.hospital.common.controller.BaseController;
import com.hospitalmanagement.hospital.common.response.APIResponse;
import com.hospitalmanagement.hospital.config.OpenApiConfig;
import com.hospitalmanagement.hospital.encounter.service.EncounterAccess;
import com.hospitalmanagement.hospital.outpatient.access.WorkspaceGrantsService.WorkspaceGrants;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/hospital/outpatient/workspace-grants")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RequiredArgsConstructor
public class WorkspaceGrantsController extends BaseController {
    private final WorkspaceGrantsService workspaceGrantsService;

    @GetMapping
    public ResponseEntity<@NonNull APIResponse<WorkspaceGrants>> workspaceGrants(
            JwtAuthenticationToken authentication
    ) {
        var grants = workspaceGrantsService.findGrants(EncounterAccess.actorId(authentication));

        return success(grants, ResponseEntity.ok().cacheControl(CacheControl.noStore()));
    }
}
