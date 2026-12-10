package com.hospitalmanagement.hospital.encounter.clinical.controller;

import com.hospitalmanagement.hospital.common.controller.BaseController;
import com.hospitalmanagement.hospital.common.response.APIResponse;
import com.hospitalmanagement.hospital.config.OpenApiConfig;
import com.hospitalmanagement.hospital.encounter.clinical.dto.ClinicalDtos.ConclusionTemplate;
import com.hospitalmanagement.hospital.encounter.clinical.dto.ClinicalDtos.Page;
import com.hospitalmanagement.hospital.encounter.clinical.dto.ClinicalDtos.RecordDiagnosis;
import com.hospitalmanagement.hospital.encounter.clinical.repository.DiagnosisRepository.Code;
import com.hospitalmanagement.hospital.encounter.clinical.repository.DiagnosisRepository.Diagnosis;

import com.hospitalmanagement.hospital.encounter.clinical.service.ClinicalDocumentationService;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/hospital")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RequiredArgsConstructor
public class DiagnosisController extends BaseController {
    private final ClinicalDocumentationService clinicalDocumentationService;

    @GetMapping("/diagnosis-codes")
    public ResponseEntity<@NonNull APIResponse<Page<Code>>> codes(
            @RequestParam(defaultValue = "")
            String q,

            @RequestParam(defaultValue = "0")
            int page,

            @RequestParam(defaultValue = "20")
            int size,

            JwtAuthenticationToken authentication
    ) {
        return success(
                clinicalDocumentationService.diagnosisCodes(q, page, size, authentication),
                response(HttpStatus.OK)
        );
    }

    @GetMapping("/encounters/{id}/diagnoses")
    public ResponseEntity<@NonNull APIResponse<Page<Diagnosis>>> diagnoses(
            @PathVariable
            UUID id,

            @RequestParam(defaultValue = "0")
            int page,

            @RequestParam(defaultValue = "20")
            int size,

            JwtAuthenticationToken authentication
    ) {
        return success(
                clinicalDocumentationService.diagnoses(id, page, size, authentication),
                response(HttpStatus.OK)
        );
    }

    @GetMapping("/conclusion-templates")
    public ResponseEntity<@NonNull APIResponse<Page<ConclusionTemplate>>> conclusionTemplates(
            @RequestParam(defaultValue = "0")
            int page,

            @RequestParam(defaultValue = "20")
            int size,

            JwtAuthenticationToken authentication
    ) {
        return success(
                clinicalDocumentationService.conclusionTemplates(page, size, authentication),
                response(HttpStatus.OK)
        );
    }

    @PostMapping("/encounters/{id}/diagnoses")
    public ResponseEntity<@NonNull APIResponse<Diagnosis>> record(
            @PathVariable
            UUID id,

            @Valid
            @RequestBody
            RecordDiagnosis request,

            JwtAuthenticationToken authentication
    ) {
        return success(
                clinicalDocumentationService.recordDiagnosis(id, request, authentication),
                response(HttpStatus.CREATED)
        );
    }

    private static ResponseEntity.BodyBuilder response(HttpStatus status) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore());
    }
}
