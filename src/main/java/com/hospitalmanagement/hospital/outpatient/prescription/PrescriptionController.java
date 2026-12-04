package com.hospitalmanagement.hospital.outpatient.prescription;

import com.hospitalmanagement.hospital.common.controller.BaseController;
import com.hospitalmanagement.hospital.common.response.APIResponse;
import com.hospitalmanagement.hospital.config.OpenApiConfig;
import com.hospitalmanagement.hospital.outpatient.OutpatientWriteResult;
import com.hospitalmanagement.hospital.outpatient.prescription.PrescriptionDtos.Create;
import com.hospitalmanagement.hospital.outpatient.prescription.PrescriptionDtos.Discard;
import com.hospitalmanagement.hospital.outpatient.prescription.PrescriptionDtos.Edit;
import com.hospitalmanagement.hospital.outpatient.prescription.PrescriptionDtos.Medication;
import com.hospitalmanagement.hospital.outpatient.prescription.PrescriptionDtos.Prescription;
import com.hospitalmanagement.hospital.outpatient.prescription.PrescriptionDtos.Replace;
import com.hospitalmanagement.hospital.outpatient.prescription.PrescriptionDtos.Sign;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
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

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/hospital/outpatient")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RequiredArgsConstructor
@Validated
public class PrescriptionController extends BaseController {
    private static final String ROOM = "/room-encounters/{encounterId}/prescriptions";
    private static final String PRESCRIPTION = ROOM + "/{prescriptionId}";

    private final PrescriptionService prescriptionService;

    @GetMapping("/medications")
    public ResponseEntity<@NonNull APIResponse<List<Medication>>> medicationCatalog(
            @RequestParam(defaultValue = "")
            @Size(max = 100)
            String q,
            @RequestParam(required = false)
            UUID after,
            @RequestParam(defaultValue = "20")
            @Min(1)
            @Max(100)
            int size,
            JwtAuthenticationToken authentication
    ) {
        return success(
                prescriptionService.catalog(q, after, size, authentication),
                noStore(HttpStatus.OK)
        );
    }

    @GetMapping(ROOM)
    public ResponseEntity<@NonNull APIResponse<List<Prescription>>> prescriptions(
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
        return success(
                prescriptionService.list(encounterId, after, size, authentication),
                noStore(HttpStatus.OK)
        );
    }

    @PostMapping(ROOM)
    public ResponseEntity<@NonNull APIResponse<Prescription>> createPrescription(
            @PathVariable
            UUID encounterId,
            @Valid
            @RequestBody
            Create request,
            JwtAuthenticationToken authentication
    ) {
        return write(prescriptionService.create(encounterId, request, authentication));
    }

    @GetMapping(PRESCRIPTION)
    public ResponseEntity<@NonNull APIResponse<Prescription>> prescription(
            @PathVariable
            UUID encounterId,
            @PathVariable
            UUID prescriptionId,
            JwtAuthenticationToken authentication
    ) {
        return success(
                prescriptionService.read(encounterId, prescriptionId, authentication),
                noStore(HttpStatus.OK)
        );
    }

    @PutMapping(PRESCRIPTION)
    public ResponseEntity<@NonNull APIResponse<Prescription>> editPrescription(
            @PathVariable
            UUID encounterId,
            @PathVariable
            UUID prescriptionId,
            @Valid
            @RequestBody
            Edit request,
            JwtAuthenticationToken authentication
    ) {
        return success(
                prescriptionService.edit(encounterId, prescriptionId, request, authentication),
                noStore(HttpStatus.OK)
        );
    }

    @PostMapping(PRESCRIPTION + "/signature")
    public ResponseEntity<@NonNull APIResponse<Prescription>> signPrescription(
            @PathVariable
            UUID encounterId,
            @PathVariable
            UUID prescriptionId,
            @Valid
            @RequestBody
            Sign request,
            JwtAuthenticationToken authentication
    ) {
        return success(
                prescriptionService.sign(encounterId, prescriptionId, request.expectedRevision(), authentication),
                noStore(HttpStatus.OK)
        );
    }

    @PostMapping(PRESCRIPTION + "/discard")
    public ResponseEntity<@NonNull APIResponse<Prescription>> discardPrescription(
            @PathVariable
            UUID encounterId,
            @PathVariable
            UUID prescriptionId,
            @Valid
            @RequestBody
            Discard request,
            JwtAuthenticationToken authentication
    ) {
        return success(
                prescriptionService.discard(encounterId, prescriptionId, request, authentication),
                noStore(HttpStatus.OK)
        );
    }

    @PostMapping(PRESCRIPTION + "/replacement")
    public ResponseEntity<@NonNull APIResponse<Prescription>> replacePrescription(
            @PathVariable
            UUID encounterId,
            @PathVariable
            UUID prescriptionId,
            @Valid
            @RequestBody
            Replace request,
            JwtAuthenticationToken authentication
    ) {
        return write(prescriptionService.replace(encounterId, prescriptionId, request, authentication));
    }

    private ResponseEntity<@NonNull APIResponse<Prescription>> write(
            OutpatientWriteResult<Prescription> result
    ) {
        return success(result.data(), noStore(result.replay() ? HttpStatus.OK : HttpStatus.CREATED));
    }

    private static ResponseEntity.BodyBuilder noStore(HttpStatus status) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore());
    }
}
