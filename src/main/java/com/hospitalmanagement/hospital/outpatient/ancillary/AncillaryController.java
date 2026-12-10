package com.hospitalmanagement.hospital.outpatient.ancillary;

import com.hospitalmanagement.hospital.common.controller.BaseController;
import com.hospitalmanagement.hospital.common.response.APIResponse;
import com.hospitalmanagement.hospital.config.OpenApiConfig;
import com.hospitalmanagement.hospital.encounter.service.EncounterAccess;
import com.hospitalmanagement.hospital.outpatient.OutpatientWriteResult;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.Approve;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.Authorization;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.Cancel;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.CashierView;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.CatalogService;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.CreateOrder;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.Deposit;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.DepositRequest;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.Draft;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.EnterResult;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.Results;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.ServiceGrant;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.VerifiedResult;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.Verify;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.WorkItem;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/hospital/outpatient")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RequiredArgsConstructor
@Validated
public class AncillaryController extends BaseController {
    private final AncillaryWorkService ancillaryWorkService;
    private final AncillaryCashierService ancillaryCashierService;
    private final AncillaryResultService ancillaryResultService;

    @GetMapping("/ancillary/catalog")
    public ResponseEntity<@NonNull APIResponse<List<CatalogService>>> catalog(
            @RequestParam(required = false)
            UUID after,

            @RequestParam(defaultValue = "20")
            @Min(1)
            @Max(100)
            int size,

            JwtAuthenticationToken authentication
    ) {
        return ok(ancillaryWorkService.catalog(after, size, authentication));
    }

    @PostMapping("/room-encounters/{encounterId}/ancillary-orders")
    public ResponseEntity<@NonNull APIResponse<WorkItem>> create(
            @PathVariable
            UUID encounterId,

            @RequestHeader("Idempotency-Key")
            @Pattern(regexp = "[A-Za-z0-9._~-]{1,128}")
            String key,

            @Valid
            @RequestBody
            CreateOrder request,

            JwtAuthenticationToken authentication
    ) {
        return write(ancillaryWorkService.create(
                encounterId,
                key,
                request,
                authentication
        ));
    }

    @GetMapping("/room-encounters/{encounterId}/ancillary-orders")
    public ResponseEntity<@NonNull APIResponse<List<WorkItem>>> roomOrders(
            @PathVariable
            UUID encounterId,

            @RequestParam(required = false)
            UUID after,

            @RequestParam(defaultValue = "20")
            @Min(1)
            @Max(100)
            int size,

            JwtAuthenticationToken authentication
    ) {
        return ok(ancillaryWorkService.roomOrders(
                encounterId,
                after,
                size,
                authentication
        ));
    }

    @PostMapping("/room-encounters/{encounterId}/ancillary-orders/{orderId}/cancel")
    public ResponseEntity<@NonNull APIResponse<WorkItem>> cancel(
            @PathVariable
            UUID encounterId,

            @PathVariable
            UUID orderId,

            @Valid
            @RequestBody
            Cancel request,

            JwtAuthenticationToken authentication
    ) {
        return ok(ancillaryWorkService.cancel(
                encounterId,
                orderId,
                request.reason(),
                authentication
        ));
    }

    @GetMapping("/visits/{visitId}/ancillary-finance")
    public ResponseEntity<@NonNull APIResponse<CashierView>> finance(
            @PathVariable
            UUID visitId,

            @RequestParam(required = false)
            UUID after,

            @RequestParam(defaultValue = "20")
            @Min(1)
            @Max(100)
            int size,

            JwtAuthenticationToken authentication
    ) {
        return ok(ancillaryCashierService.view(
                visitId,
                EncounterAccess.actorId(authentication),
                after,
                size
        ));
    }

    @PostMapping("/visits/{visitId}/ancillary-authorizations")
    public ResponseEntity<@NonNull APIResponse<Authorization>> approve(
            @PathVariable
            UUID visitId,

            @RequestHeader("Idempotency-Key")
            @Pattern(regexp = "[A-Za-z0-9._~-]{1,128}")
            String key,

            @Valid
            @RequestBody
            Approve request,

            JwtAuthenticationToken authentication
    ) {
        UUID actor = EncounterAccess.actorId(authentication);
        return write(ancillaryCashierService.approve(visitId, actor, key, request));
    }

    @PostMapping("/visits/{visitId}/ancillary-deposits")
    public ResponseEntity<@NonNull APIResponse<Deposit>> deposit(
            @PathVariable
            UUID visitId,

            @Valid
            @RequestBody
            DepositRequest request,

            JwtAuthenticationToken authentication
    ) {
        return write(ancillaryCashierService.deposit(
                visitId,
                EncounterAccess.actorId(authentication),
                request
        ));
    }

    @GetMapping("/ancillary/service-grants")
    public ResponseEntity<@NonNull APIResponse<List<ServiceGrant>>> activeGrants(
            @RequestParam(required = false)
            UUID after,

            @RequestParam(defaultValue = "20")
            @Min(1)
            @Max(100)
            int size,

            JwtAuthenticationToken authentication
    ) {
        return ok(ancillaryWorkService.activeGrants(after, size, authentication));
    }

    @GetMapping("/ancillary/services/{serviceId}/worklist")
    public ResponseEntity<@NonNull APIResponse<List<WorkItem>>> worklist(
            @PathVariable
            UUID serviceId,

            @RequestParam(required = false)
            UUID after,

            @RequestParam(defaultValue = "20")
            @Min(1)
            @Max(100)
            int size,

            JwtAuthenticationToken authentication
    ) {
        return ok(ancillaryWorkService.worklist(
                serviceId,
                EncounterAccess.actorId(authentication),
                after,
                size
        ));
    }

    @PostMapping("/ancillary/services/{serviceId}/orders/{orderId}/start")
    public ResponseEntity<@NonNull APIResponse<WorkItem>> start(
            @PathVariable
            UUID serviceId,

            @PathVariable
            UUID orderId,

            JwtAuthenticationToken authentication
    ) {
        return ok(ancillaryWorkService.start(
                serviceId,
                orderId,
                EncounterAccess.actorId(authentication)
        ));
    }

    @PostMapping("/ancillary/services/{serviceId}/orders/{orderId}/work-start")
    public ResponseEntity<@NonNull APIResponse<WorkItem>> begin(
            @PathVariable
            UUID serviceId,

            @PathVariable
            UUID orderId,

            JwtAuthenticationToken authentication
    ) {
        return ok(ancillaryWorkService.begin(
                serviceId,
                orderId,
                EncounterAccess.actorId(authentication)
        ));
    }

    @PostMapping("/ancillary/services/{serviceId}/orders/{orderId}/performance")
    public ResponseEntity<@NonNull APIResponse<WorkItem>> perform(
            @PathVariable
            UUID serviceId,

            @PathVariable
            UUID orderId,

            JwtAuthenticationToken authentication
    ) {
        return ok(ancillaryWorkService.perform(
                serviceId,
                orderId,
                EncounterAccess.actorId(authentication)
        ));
    }

    @PutMapping("/ancillary/services/{serviceId}/orders/{orderId}/result-draft")
    public ResponseEntity<@NonNull APIResponse<Draft>> draft(
            @PathVariable
            UUID serviceId,

            @PathVariable
            UUID orderId,

            @Valid
            @RequestBody
            EnterResult request,

            JwtAuthenticationToken authentication
    ) {
        UUID actor = EncounterAccess.actorId(authentication);
        return ok(ancillaryResultService.enter(serviceId, orderId, actor, request));
    }

    @PostMapping("/ancillary/services/{serviceId}/orders/{orderId}/result-verification")
    public ResponseEntity<@NonNull APIResponse<VerifiedResult>> verify(
            @PathVariable
            UUID serviceId,

            @PathVariable
            UUID orderId,

            @Valid
            @RequestBody
            Verify request,

            JwtAuthenticationToken authentication
    ) {
        UUID actor = EncounterAccess.actorId(authentication);
        return ok(ancillaryResultService.verify(
                serviceId,
                orderId,
                actor,
                request.draftId()
        ));
    }

    @GetMapping("/ancillary/services/{serviceId}/orders/{orderId}/results")
    public ResponseEntity<@NonNull APIResponse<Results>> staffResults(
            @PathVariable
            UUID serviceId,

            @PathVariable
            UUID orderId,

            @RequestParam(required = false)
            Integer before,

            @RequestParam(defaultValue = "20")
            @Min(1)
            @Max(100)
            int size,

            JwtAuthenticationToken authentication
    ) {
        UUID actor = EncounterAccess.actorId(authentication);
        return ok(ancillaryResultService.forStaff(
                serviceId,
                orderId,
                actor,
                before,
                size
        ));
    }

    @GetMapping("/visits/{visitId}/room-encounters/{encounterId}"
            + "/ancillary-orders/{orderId}/results")
    public ResponseEntity<@NonNull APIResponse<Results>> clinicalResults(
            @PathVariable
            UUID visitId,

            @PathVariable
            UUID encounterId,

            @PathVariable
            UUID orderId,

            @RequestParam(required = false)
            Integer before,

            @RequestParam(defaultValue = "20")
            @Min(1)
            @Max(100)
            int size,

            JwtAuthenticationToken authentication
    ) {
        return ok(ancillaryResultService.forDoctor(
                visitId,
                encounterId,
                orderId,
                before,
                size,
                authentication
        ));
    }

    private <T> ResponseEntity<@NonNull APIResponse<T>> ok(T data) {
        return success(
                data,
                ResponseEntity.ok().cacheControl(CacheControl.noStore())
        );
    }

    private <T> ResponseEntity<@NonNull APIResponse<T>> write(
            OutpatientWriteResult<T> result
    ) {
        HttpStatus status = result.replay()
                ? HttpStatus.OK
                : HttpStatus.CREATED;

        var response = ResponseEntity
                .status(status)
                .cacheControl(CacheControl.noStore());

        return success(result.data(), response);
    }
}
