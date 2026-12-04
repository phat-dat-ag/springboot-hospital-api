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
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.Draft;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.EnterResult;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.Results;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.VerifiedResult;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.Verify;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.WorkItem;

import io.swagger.v3.oas.annotations.Operation;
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
    @Operation(summary = "List active priced ancillary services as an eligible physician")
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
    @Operation(summary = "Order a service for the assigned in-progress room")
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
    @Operation(summary = "Review ancillary orders for the currently assigned room")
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
    @Operation(summary = "Cancel unperformed work for the assigned room")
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
    @Operation(summary = "Review posted money and order commitments as an assigned cashier")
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
    @Operation(summary = "Authorize selected ancillary orders as an assigned cashier")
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

    @GetMapping("/ancillary/services/{serviceId}/worklist")
    @Operation(summary = "List assigned-service ancillary work and its authorization state")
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
    @Operation(summary = "Claim authorized work as an assigned service operator")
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

    @PostMapping("/ancillary/services/{serviceId}/orders/{orderId}/performance")
    @Operation(summary = "Record performed work and post its approved charge")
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
    @Operation(summary = "Enter a result or correction draft for performed work")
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
    @Operation(summary = "Verify the reviewed draft as a distinct assigned verifier")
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
    @Operation(summary = "Read authorized service result history and visible draft")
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
    @Operation(summary = "Read verified result history for the currently assigned room")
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
