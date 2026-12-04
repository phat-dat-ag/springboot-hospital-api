package com.hospitalmanagement.hospital.outpatient.finalization;

import com.hospitalmanagement.hospital.common.controller.BaseController;
import com.hospitalmanagement.hospital.common.response.APIResponse;
import com.hospitalmanagement.hospital.config.OpenApiConfig;
import com.hospitalmanagement.hospital.outpatient.finalization.FinalizationDtos.Confirm;
import com.hospitalmanagement.hospital.outpatient.finalization.FinalizationDtos.FinalizedVisit;
import com.hospitalmanagement.hospital.outpatient.finalization.FinalizationDtos.Review;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/hospital/outpatient/visits/{visitId}")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RequiredArgsConstructor
public class FinalizationController extends BaseController {
    private final FinalizationService finalizationService;

    @GetMapping("/finalization-review")
    public ResponseEntity<@NonNull APIResponse<Review>> finalizationReview(
            @PathVariable
            UUID visitId,

            JwtAuthenticationToken authentication
    ) {
        return success(
                finalizationService.review(visitId, authentication),
                noStore(HttpStatus.OK)
        );
    }

    @PostMapping("/finalization")
    public ResponseEntity<@NonNull APIResponse<FinalizedVisit>> finalizeVisit(
            @PathVariable
            UUID visitId,

            @Valid
            @RequestBody
            Confirm request,

            JwtAuthenticationToken authentication
    ) {
        var result = finalizationService.confirm(visitId, request, authentication);

        return success(
                result.data(),
                noStore(result.replay()
                        ? HttpStatus.OK
                        : HttpStatus.CREATED)
        );
    }

    @GetMapping("/finalization")
    public ResponseEntity<@NonNull APIResponse<FinalizedVisit>> finalizedVisitHistory(
            @PathVariable
            UUID visitId,
            JwtAuthenticationToken authentication
    ) {
        return success(
                finalizationService.history(visitId, authentication),
                noStore(HttpStatus.OK)
        );
    }

    private static ResponseEntity.BodyBuilder noStore(HttpStatus status) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore());
    }
}
