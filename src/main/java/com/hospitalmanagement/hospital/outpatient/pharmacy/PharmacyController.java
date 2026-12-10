package com.hospitalmanagement.hospital.outpatient.pharmacy;

import com.hospitalmanagement.hospital.common.controller.BaseController;
import com.hospitalmanagement.hospital.common.response.APIResponse;
import com.hospitalmanagement.hospital.config.OpenApiConfig;
import com.hospitalmanagement.hospital.outpatient.VisitLookupRequest;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.ConfigureProduct;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.ConfirmPurchase;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.PrescriptionPage;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.ProductPrice;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.PurchaseReview;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.ReceiveStock;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.SaleReceipt;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.SettledVisitPage;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.StockReceipt;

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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/hospital/outpatient/pharmacy")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RequiredArgsConstructor
@Validated
public class PharmacyController extends BaseController {
    private static final String PRESCRIPTIONS = "/visits/{visitId}/prescriptions";
    private static final String PRESCRIPTION = PRESCRIPTIONS + "/{prescriptionId}";
    private static final String PRODUCT = "/catalog/{medicationId}";

    private final PharmacyService pharmacyService;
    private final PharmacyInventoryService pharmacyInventoryService;

    @PostMapping("/visits/lookup")
    public ResponseEntity<@NonNull APIResponse<SettledVisitPage>> lookupVisits(
            @Valid
            @RequestBody
            VisitLookupRequest request,

            JwtAuthenticationToken authentication
    ) {
        return success(
                pharmacyService.lookupVisits(request, authentication),
                noStore(HttpStatus.OK)
        );
    }

    @GetMapping(PRESCRIPTIONS)
    public ResponseEntity<@NonNull APIResponse<PrescriptionPage>> prescriptions(
            @PathVariable
            UUID visitId,

            @RequestParam(required = false)
            UUID after,

            @RequestParam(defaultValue = "20")
            @Min(1)
            @Max(50)
            int size,

            JwtAuthenticationToken authentication
    ) {
        return success(
                pharmacyService.prescriptions(visitId, after, size, authentication),
                noStore(HttpStatus.OK)
        );
    }

    @GetMapping(PRESCRIPTION + "/review")
    public ResponseEntity<@NonNull APIResponse<PurchaseReview>> review(
            @PathVariable
            UUID visitId,

            @PathVariable
            UUID prescriptionId,

            JwtAuthenticationToken authentication
    ) {
        return success(
                pharmacyService.review(visitId, prescriptionId, authentication),
                noStore(HttpStatus.OK)
        );
    }

    @PostMapping(PRESCRIPTION + "/sale")
    public ResponseEntity<@NonNull APIResponse<SaleReceipt>> confirm(
            @PathVariable
            UUID visitId,

            @PathVariable
            UUID prescriptionId,

            @Valid
            @RequestBody
            ConfirmPurchase request,

            JwtAuthenticationToken authentication
    ) {
        var result = pharmacyService.confirm(visitId, prescriptionId, request, authentication);

        return success(
                result.data(),
                noStore(result.replay() ? HttpStatus.OK : HttpStatus.CREATED)
        );
    }

    @GetMapping(PRESCRIPTION + "/sale")
    public ResponseEntity<@NonNull APIResponse<SaleReceipt>> receipt(
            @PathVariable
            UUID visitId,

            @PathVariable
            UUID prescriptionId,

            JwtAuthenticationToken authentication
    ) {
        return success(
                pharmacyService.receipt(visitId, prescriptionId, authentication),
                noStore(HttpStatus.OK)
        );
    }

    @PutMapping(PRODUCT)
    public ResponseEntity<@NonNull APIResponse<ProductPrice>> configure(
            @PathVariable
            UUID medicationId,

            @Valid
            @RequestBody
            ConfigureProduct request,

            JwtAuthenticationToken authentication
    ) {
        return success(
                pharmacyInventoryService.configure(medicationId, request, authentication),
                noStore(HttpStatus.OK)
        );
    }

    @PostMapping(PRODUCT + "/stock-receipts")
    public ResponseEntity<@NonNull APIResponse<StockReceipt>> receiveStock(
            @PathVariable
            UUID medicationId,

            @Valid
            @RequestBody
            ReceiveStock request,

            JwtAuthenticationToken authentication
    ) {
        var result = pharmacyInventoryService.receive(medicationId, request, authentication);

        return success(
                result.data(),
                noStore(result.replay() ? HttpStatus.OK : HttpStatus.CREATED)
        );
    }

    private static ResponseEntity.BodyBuilder noStore(HttpStatus status) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore());
    }
}
