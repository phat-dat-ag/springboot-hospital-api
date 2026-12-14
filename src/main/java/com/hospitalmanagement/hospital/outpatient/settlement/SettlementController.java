package com.hospitalmanagement.hospital.outpatient.settlement;

import com.hospitalmanagement.hospital.common.controller.BaseController;
import com.hospitalmanagement.hospital.common.response.APIResponse;
import com.hospitalmanagement.hospital.config.OpenApiConfig;
import com.hospitalmanagement.hospital.outpatient.VisitLookupRequest;
import com.hospitalmanagement.hospital.outpatient.settlement.SettlementDtos.CashierVisitPage;
import com.hospitalmanagement.hospital.outpatient.settlement.SettlementDtos.ConfirmSettlement;
import com.hospitalmanagement.hospital.outpatient.settlement.SettlementDtos.Outcome;
import com.hospitalmanagement.hospital.outpatient.settlement.SettlementDtos.SettlementReview;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/hospital/outpatient")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RequiredArgsConstructor
public class SettlementController extends BaseController {
    private final SettlementService settlementService;

    @PostMapping("/cashier/visits/lookup")
    public ResponseEntity<@NonNull APIResponse<CashierVisitPage>> lookupVisits(
            @Valid
            @RequestBody
            VisitLookupRequest request,

            @RequestParam(defaultValue = "false")
            boolean settled,

            JwtAuthenticationToken authentication
    ) {
        return success(
                settlementService.lookupVisits(request, settled, authentication),
                ResponseEntity.ok().cacheControl(CacheControl.noStore())
        );
    }

    @GetMapping("/visits/{visitId}/settlement-review")
    public ResponseEntity<@NonNull APIResponse<SettlementReview>> review(
            @PathVariable
            UUID visitId,

            JwtAuthenticationToken authentication
    ) {
        return success(settlementService.review(visitId, authentication),
                ResponseEntity.ok().cacheControl(CacheControl.noStore()));
    }

    @PostMapping("/visits/{visitId}/settlement")
    public ResponseEntity<@NonNull APIResponse<Outcome>> confirm(
            @PathVariable
            UUID visitId,

            @Valid
            @RequestBody
            ConfirmSettlement request,

            JwtAuthenticationToken authentication
    ) {
        var outcome = settlementService.confirm(visitId, request, authentication);

        HttpStatus status = outcome.replay()
                ? HttpStatus.OK
                : HttpStatus.CREATED;

        return success(
                outcome.data(),
                ResponseEntity.status(status).cacheControl(CacheControl.noStore())
        );
    }
}
