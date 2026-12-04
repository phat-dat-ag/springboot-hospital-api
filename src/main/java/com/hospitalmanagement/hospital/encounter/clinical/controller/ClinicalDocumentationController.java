package com.hospitalmanagement.hospital.encounter.clinical.controller;

import com.hospitalmanagement.hospital.common.controller.BaseController;
import com.hospitalmanagement.hospital.common.response.APIResponse;
import com.hospitalmanagement.hospital.config.OpenApiConfig;
import com.hospitalmanagement.hospital.encounter.clinical.service.ClinicalDocumentationService;
import com.hospitalmanagement.hospital.encounter.clinical.dto.ClinicalDtos;
import com.hospitalmanagement.hospital.encounter.clinical.dto.ClinicalDtos.CreateNote;
import com.hospitalmanagement.hospital.encounter.clinical.dto.ClinicalDtos.EditNote;
import com.hospitalmanagement.hospital.encounter.clinical.dto.ClinicalDtos.Note;
import com.hospitalmanagement.hospital.encounter.clinical.dto.ClinicalDtos.NoteSummary;
import com.hospitalmanagement.hospital.encounter.clinical.dto.ClinicalDtos.Page;
import com.hospitalmanagement.hospital.encounter.clinical.dto.ClinicalDtos.RecordVitals;
import com.hospitalmanagement.hospital.encounter.clinical.dto.ClinicalDtos.SignNote;
import com.hospitalmanagement.hospital.encounter.clinical.dto.ClinicalDtos.Vitals;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/hospital/encounters/{id}")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RequiredArgsConstructor
public class ClinicalDocumentationController extends BaseController {
    private final ClinicalDocumentationService clinicalDocumentationService;

    @PostMapping("/vitals")
    public ResponseEntity<@NonNull APIResponse<Vitals>> recordVitals(
            @PathVariable
            UUID id,

            @Valid
            @RequestBody
            RecordVitals request,

            JwtAuthenticationToken authentication
    ) {
        return success(
                clinicalDocumentationService.recordVitals(id, request, authentication),
                response(HttpStatus.CREATED)
        );
    }

    @GetMapping("/vitals")
    public ResponseEntity<@NonNull APIResponse<Page<Vitals>>> vitals(
            @PathVariable
            UUID id,

            @RequestParam(defaultValue = "0")
            int page,

            @RequestParam(defaultValue = "20")
            int size,

            JwtAuthenticationToken authentication
    ) {
        return success(
                clinicalDocumentationService.vitals(id, page, size, authentication),
                response(HttpStatus.OK)
        );
    }

    @PostMapping("/notes")
    public ResponseEntity<@NonNull APIResponse<Note>> create(
            @PathVariable
            UUID id,

            @Valid
            @RequestBody
            CreateNote request,

            JwtAuthenticationToken authentication
    ) {
        return success(
                clinicalDocumentationService.create(id, request, authentication),
                response(HttpStatus.CREATED)
        );
    }

    @GetMapping("/notes")
    public ResponseEntity<@NonNull APIResponse<Page<NoteSummary>>> notes(
            @PathVariable
            UUID id,

            @RequestParam(defaultValue = "0")
            int page,

            @RequestParam(defaultValue = "20")
            int size,

            JwtAuthenticationToken authentication
    ) {
        return success(
                clinicalDocumentationService.notes(id, page, size, authentication),
                response(HttpStatus.OK)
        );
    }

    @GetMapping("/notes/{noteId}")
    public ResponseEntity<@NonNull APIResponse<Note>> note(
            @PathVariable
            UUID id,

            @PathVariable
            UUID noteId,

            JwtAuthenticationToken authentication
    ) {
        return success(
                clinicalDocumentationService.note(id, noteId, authentication),
                response(HttpStatus.OK)
        );
    }

    @PatchMapping("/notes/{noteId}")
    public ResponseEntity<@NonNull APIResponse<Note>> edit(
            @PathVariable
            UUID id,

            @PathVariable
            UUID noteId,

            @Valid
            @RequestBody
            EditNote request,

            JwtAuthenticationToken authentication
    ) {
        return success(
                clinicalDocumentationService.edit(id, noteId, request, authentication),
                response(HttpStatus.OK)
        );
    }

    @PostMapping("/notes/{noteId}/signature")
    public ResponseEntity<@NonNull APIResponse<Note>> sign(
            @PathVariable
            UUID id,

            @PathVariable
            UUID noteId,

            @Valid
            @RequestBody
            SignNote request,

            JwtAuthenticationToken authentication
    ) {
        return success(
                clinicalDocumentationService.sign(id, noteId, request, authentication),
                response(HttpStatus.OK)
        );
    }

    @GetMapping("/conclusion")
    public ResponseEntity<@NonNull APIResponse<ClinicalDtos.Conclusion>> readConclusion(
            @PathVariable
            UUID id,

            JwtAuthenticationToken authentication
    ) {
        return success(
                clinicalDocumentationService.conclusion(id, authentication),
                response(HttpStatus.OK)
        );
    }

    @PutMapping("/conclusion")
    public ResponseEntity<@NonNull APIResponse<ClinicalDtos.Conclusion>> conclusion(
            @PathVariable
            UUID id,

            @Valid
            @RequestBody
            ClinicalDtos.UpdateConclusion request,

            JwtAuthenticationToken authentication
    ) {
        return success(
                clinicalDocumentationService.updateConclusion(id, request, authentication),
                response(HttpStatus.OK)
        );
    }

    private static ResponseEntity.BodyBuilder response(HttpStatus status) {
        return ResponseEntity
                .status(status)
                .cacheControl(CacheControl.noStore());
    }
}
