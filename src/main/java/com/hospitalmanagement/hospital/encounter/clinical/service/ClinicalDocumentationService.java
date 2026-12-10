package com.hospitalmanagement.hospital.encounter.clinical.service;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.encounter.clinical.repository.DiagnosisRepository;
import com.hospitalmanagement.hospital.encounter.clinical.dto.ClinicalDtos;
import com.hospitalmanagement.hospital.encounter.clinical.dto.ClinicalDtos.CreateNote;
import com.hospitalmanagement.hospital.encounter.clinical.dto.ClinicalDtos.EditNote;
import com.hospitalmanagement.hospital.encounter.clinical.dto.ClinicalDtos.Note;
import com.hospitalmanagement.hospital.encounter.clinical.dto.ClinicalDtos.NoteSummary;
import com.hospitalmanagement.hospital.encounter.clinical.dto.ClinicalDtos.Page;
import com.hospitalmanagement.hospital.encounter.clinical.dto.ClinicalDtos.RecordVitals;
import com.hospitalmanagement.hospital.encounter.clinical.dto.ClinicalDtos.SignNote;
import com.hospitalmanagement.hospital.encounter.clinical.dto.ClinicalDtos.Vitals;
import com.hospitalmanagement.hospital.doctor.service.DoctorEligibility;
import com.hospitalmanagement.hospital.doctor.entity.Doctor;
import com.hospitalmanagement.hospital.encounter.clinical.repository.ClinicalDocumentationRepository;
import com.hospitalmanagement.hospital.encounter.enums.EncounterStatus;
import com.hospitalmanagement.hospital.encounter.entity.MedicalEncounter;
import com.hospitalmanagement.hospital.doctor.repository.DoctorRepository;
import com.hospitalmanagement.hospital.encounter.repository.MedicalEncounterRepository;
import com.hospitalmanagement.hospital.encounter.service.EncounterAccess;
import com.hospitalmanagement.hospital.outpatient.OutpatientVisitRepository;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareStore;
import com.hospitalmanagement.hospital.patient.entity.ClinicalAuditLog;
import com.hospitalmanagement.hospital.patient.entity.MedicalRecordAccessLog;
import com.hospitalmanagement.hospital.patient.entity.Patient;
import com.hospitalmanagement.hospital.patient.enums.AuditActorType;
import com.hospitalmanagement.hospital.patient.enums.AuditOperation;
import com.hospitalmanagement.hospital.patient.enums.RecordAccessOperation;
import com.hospitalmanagement.hospital.patient.enums.RecordAccessOutcome;
import com.hospitalmanagement.hospital.patient.repository.ClinicalAuditLogRepository;
import com.hospitalmanagement.hospital.patient.repository.MedicalRecordAccessLogRepository;
import com.hospitalmanagement.hospital.patient.repository.PatientRepository;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import com.hospitalmanagement.hospital.logging.PersistenceLogging;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@Validated
@RequiredArgsConstructor
public class ClinicalDocumentationService {
    private static final String NOTE_ENTITY = "clinical_notes";
    private static final String VITAL_ENTITY = "vital_signs";
    private static final int MAX_PAGE_SIZE = 50;
    private static final Instant EARLIEST_MEASUREMENT = Instant.parse("0001-01-01T00:00:00Z");

    private final EncounterAccess encounterAccess;
    private final DoctorEligibility doctorEligibility;
    private final MedicalEncounterRepository medicalEncounterRepository;
    private final RoomCareStore roomCareStore;
    private final OutpatientVisitRepository outpatientVisitRepository;
    private final DoctorRepository doctorRepository;
    private final PatientRepository patientRepository;
    private final ClinicalDocumentationRepository clinicalDocumentationRepository;
    private final DiagnosisRepository diagnosisRepository;
    private final ClinicalAuditLogRepository clinicalAuditLogRepository;
    private final MedicalRecordAccessLogRepository medicalRecordAccessLogRepository;
    private final JdbcClient jdbc;
    private final Clock clinicClock;

    @Transactional
    public Vitals recordVitals(
            UUID id,

            @Valid
            @NotNull
            RecordVitals request,

            JwtAuthenticationToken authentication
    ) {
        Context scope = scope(id, authentication, true);

        Instant now = clinicClock.instant();
        Instant measured = request.measuredAt() == null ? now : request.measuredAt();

        if (request.measurements().isEmpty()
                || measured.isBefore(EARLIEST_MEASUREMENT)
                || measured.isAfter(now)
        ) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        Vitals vital = clinicalDocumentationRepository.insertVitals(
                id,
                scope.actor(),
                measured,
                request.measurements()
        );

        writeAudit(
                scope,
                AuditOperation.CREATE,
                VITAL_ENTITY,
                vital.id(),
                vital.createdAt()
        );

        return vital;
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public Page<Vitals> vitals(
            UUID id,
            int page,
            int size,
            JwtAuthenticationToken authentication
    ) {
        long offset = offset(page, size);

        Context scope = scope(id, authentication, false);

        var rows = clinicalDocumentationRepository.vitals(id, offset, size + 1);

        readAudit(
                scope,
                RecordAccessOperation.SEARCH,
                "medical_encounters",
                id,
                "encounter_vitals"
        );

        return page(rows, page, size);
    }

    @Transactional
    public Note create(
            UUID id,

            @Valid
            @NotNull
            CreateNote request,

            JwtAuthenticationToken authentication
    ) {
        Context scope = scope(id, authentication, true);

        Note note = clinicalDocumentationRepository.insertNote(
                id,
                scope.doctor(),
                request.type() == null ? "assessment" : request.type(),
                safeContent(request.content())
        );

        writeAudit(
                scope,
                AuditOperation.CREATE,
                NOTE_ENTITY,
                note.id(),
                note.createdAt()
        );

        return note;
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public Page<NoteSummary> notes(
            UUID id,
            int page,
            int size,
            JwtAuthenticationToken authentication
    ) {
        long offset = offset(page, size);

        Context scope = scope(id, authentication, false);

        var rows = clinicalDocumentationRepository.notes(
                id,
                scope.doctor(),
                scope.allowDrafts(),
                offset, size + 1
        );

        readAudit(
                scope,
                RecordAccessOperation.SEARCH,
                "medical_encounters",
                id,
                "encounter_notes"
        );

        return page(rows, page, size);
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public Note note(UUID id, UUID noteId, JwtAuthenticationToken authentication) {
        Context scope = scope(id, authentication, false);

        Note note = clinicalDocumentationRepository.note(
                        id, noteId,
                        scope.doctor(),
                        scope.allowDrafts(),
                        false
                )
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.CLINICAL_NOTE_NOT_FOUND
                ));

        readAudit(
                scope,
                RecordAccessOperation.VIEW,
                NOTE_ENTITY,
                noteId,
                "encounter_note"
        );

        return note;
    }

    @Transactional
    public Note edit(
            UUID id,

            UUID noteId,

            @Valid
            @NotNull
            EditNote request,

            JwtAuthenticationToken authentication
    ) {
        Context scope = scope(id, authentication, true);

        requireDraft(scope, id, noteId, request.expectedRevision());

        Note note = clinicalDocumentationRepository.edit(
                id,
                noteId,
                safeContent(request.content())
        );

        writeAudit(scope, AuditOperation.UPDATE, NOTE_ENTITY, noteId, note.updatedAt());

        return note;
    }

    @Transactional
    public Note sign(
            UUID id,

            UUID noteId,

            @Valid
            @NotNull
            SignNote request,

            JwtAuthenticationToken authentication
    ) {
        Context scope = scope(id, authentication, true);

        requireDraft(scope, id, noteId, request.expectedRevision());

        Note note = clinicalDocumentationRepository.sign(id, noteId);

        writeAudit(scope, AuditOperation.SIGN, NOTE_ENTITY, noteId, note.signedAt());

        return note;
    }

    @Transactional
    public ClinicalDtos.Conclusion updateConclusion(
            UUID id,
            @Valid @NotNull ClinicalDtos.UpdateConclusion request,
            JwtAuthenticationToken authentication
    ) {
        String conclusion = safeContent(request.conclusion()).strip();

        if (conclusion
                .codePoints()
                .noneMatch(point -> !Character.isWhitespace(point) && !Character.isSpaceChar(point))
        ) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        Context scope = scope(id, authentication, true);

        try {
            String templateCode = request.templateCode();
            String templateText = null;

            if (templateCode != null) {
                templateCode = safeContent(templateCode).strip();
                templateText = clinicalDocumentationRepository.activeTemplateForShare(templateCode)
                        .orElseThrow(() -> new BusinessException(
                                ErrorCode.CONCLUSION_TEMPLATE_NOT_FOUND
                        ))
                        .text();
            }

            String storedCode = templateCode;
            String storedText = templateText;
            var updated = PersistenceLogging.observeWrite(
                    "ClinicalDocumentationService.updateConclusion",
                    () -> jdbc.sql("""
                                    UPDATE medical_encounters SET clinical_conclusion = :conclusion,
                                        conclusion_template_code = :code,
                                        conclusion_template_text = :text
                                    WHERE id = :id AND status = 'in_progress'
                                    RETURNING updated_at
                                    """)
                            .param("conclusion", conclusion)
                            .param("code", storedCode)
                            .param("text", storedText)
                            .param("id", id)
                            .query(OffsetDateTime.class)
                            .optional()
            );
            Instant updatedAt = updated
                    .orElseThrow(() -> new BusinessException(
                            ErrorCode.CLINICAL_ENCOUNTER_NOT_IN_PROGRESS
                    ))
                    .toInstant();

            writeAudit(scope, AuditOperation.UPDATE, "medical_encounters", id, updatedAt);

            return new ClinicalDtos.Conclusion(
                    conclusion,
                    updatedAt,
                    storedCode,
                    storedText
            );
        } catch (DataAccessException failure) {
            throw new BusinessException(ErrorCode.CLINICAL_DOCUMENTATION_FAILED);
        }
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public ClinicalDtos.Conclusion conclusion(
            UUID id,
            JwtAuthenticationToken authentication
    ) {
        Context scope = scope(id, authentication, false);
        readAudit(
                scope,
                RecordAccessOperation.VIEW,
                "medical_encounters",
                id,
                "encounter_conclusion"
        );

        return new ClinicalDtos.Conclusion(
                scope.encounter().getClinicalConclusion(),
                scope.encounter().getUpdatedAt(),
                scope.encounter().getConclusionTemplateCode(),
                scope.encounter().getConclusionTemplateText()
        );
    }

    public Page<ClinicalDtos.ConclusionTemplate> conclusionTemplates(
            int page,
            int size,
            JwtAuthenticationToken authentication
    ) {
        UUID actor = EncounterAccess.actorId(authentication);
        EncounterAccess.requireRole(authentication, "ROLE_DOCTOR");

        long offset = offset(page, size);

        encounterAccess.requireActiveDoctor(actor);

        var templates = clinicalDocumentationRepository.conclusionTemplates(offset, size + 1);

        return page(templates, page, size);
    }

    public Page<DiagnosisRepository.Code> diagnosisCodes(
            String query,
            int page,
            int size,
            JwtAuthenticationToken authentication
    ) {
        UUID actor = EncounterAccess.actorId(authentication);

        EncounterAccess.requireRole(authentication, "ROLE_DOCTOR");

        if (query == null || query.length() > 100 || query.indexOf(0) >= 0) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        long offset = offset(page, size);

        encounterAccess.requireActiveDoctor(actor);

        return page(diagnosisRepository.codes(query.strip(), offset, size + 1), page, size);
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public Page<DiagnosisRepository.Diagnosis> diagnoses(
            UUID id,
            int page,
            int size,
            JwtAuthenticationToken authentication
    ) {
        long offset = offset(page, size);

        Context scope = scope(id, authentication, false);

        var rows = diagnosisRepository.diagnoses(id, offset, size + 1);

        readAudit(
                scope,
                RecordAccessOperation.SEARCH,
                "medical_encounters",
                id,
                "encounter_diagnoses"
        );

        return page(rows, page, size);
    }

    @Transactional
    public DiagnosisRepository.Diagnosis recordDiagnosis(
            UUID id,

            @Valid
            @NotNull
            ClinicalDtos.RecordDiagnosis request,

            JwtAuthenticationToken authentication
    ) {
        Context scope = scope(id, authentication, true);

        String description = request.clinicalDescription() == null
                ? null
                : safeContent(request.clinicalDescription()).strip();

        try {
            var code = diagnosisRepository.activeCodeForShare(request.diagnosisCodeId())
                    .orElseThrow(
                            () -> new BusinessException(
                                    ErrorCode.DIAGNOSIS_CODE_NOT_FOUND
                            )
                    );
            var diagnosis = diagnosisRepository.insert(
                            id,
                            scope.doctor(),
                            code,
                            request.primary(),
                            description == null || description.isEmpty()
                                    ? null
                                    : description
                    )
                    .orElseThrow(
                            () -> new BusinessException(
                                    ErrorCode.ENCOUNTER_DIAGNOSIS_CONFLICT
                            )
                    );

            diagnosisRepository.recordHistory(diagnosis, scope.actor());

            writeAudit(
                    scope,
                    AuditOperation.CREATE,
                    "encounter_diagnoses",
                    diagnosis.id(),
                    diagnosis.diagnosedAt()
            );

            return diagnosis;
        } catch (PessimisticLockingFailureException failure) {
            throw new BusinessException(ErrorCode.ENCOUNTER_LOCK_CONFLICT);
        } catch (DataAccessException failure) {
            throw new BusinessException(ErrorCode.CLINICAL_DOCUMENTATION_FAILED);
        }
    }

    private void requireDraft(
            Context scope,
            UUID encounter,
            UUID noteId,
            String revision
    ) {
        Note note = clinicalDocumentationRepository.note(
                        encounter, noteId, scope.doctor(), true, true
                )
                .filter(record -> record.authorDoctorId().equals(scope.doctor()))
                .orElseThrow(() -> new BusinessException(ErrorCode.CLINICAL_NOTE_NOT_FOUND));

        if (!"draft".equals(note.status()) || !note.revision().equals(revision)) {
            throw new BusinessException(ErrorCode.CLINICAL_NOTE_CONFLICT);
        }
    }

    private Context scope(
            UUID id,
            JwtAuthenticationToken authentication,
            boolean write
    ) {
        UUID actor = EncounterAccess.actorId(authentication);

        EncounterAccess.requireRole(authentication, "ROLE_DOCTOR");

        UUID doctor = encounterAccess.requireActiveDoctor(actor);

        try {
            return scopedEncounter(id, actor, doctor, write);
        } catch (PessimisticLockingFailureException failure) {
            throw new BusinessException(ErrorCode.ENCOUNTER_LOCK_CONFLICT);
        }
    }

    private Context scopedEncounter(
            UUID id,
            UUID actor,
            UUID doctorId,
            boolean write
    ) {
        if (write) {
            jdbc.sql("select set_config('lock_timeout', '3s', true)").query(String.class).single();
        }

        var managedVisit = medicalEncounterRepository.findManagedVisitId(id);

        Optional<MedicalEncounter> scoped;

        if (managedVisit.isPresent()) {
            outpatientVisitRepository.lockVisit(managedVisit.get(), write);

            if (!roomCareStore.hasChartAccessState(id)) {
                throw notFound();
            }

            scoped = write
                    ? medicalEncounterRepository.findManagedForUpdate(id)
                    : medicalEncounterRepository.findById(id);
        } else {
            scoped = write
                    ? medicalEncounterRepository.findByIdForUpdate(id)
                    : medicalEncounterRepository.findByIdAndRoomIdIsNull(id);
        }

        var encounter = scoped
                .filter(item -> item.getDoctor() != null
                        && doctorId.equals(item.getDoctor().getId()))
                .orElseThrow(ClinicalDocumentationService::notFound);
        UUID patientId = encounter.getPatient().getId();
        var patientRecord = write
                ? patientRepository.findByIdForUpdate(patientId)
                : patientRepository.findById(patientId);
        Patient patient = patientRecord
                .filter(item -> item.getDeletedAt() == null)
                .orElseThrow(ClinicalDocumentationService::notFound);
        var doctorRecord = write
                ? doctorRepository.findByIdForUpdate(doctorId)
                : doctorRepository.findById(doctorId);
        Doctor doctor = doctorRecord
                .filter(item -> item.getDeletedAt() == null
                        && actor.equals(item.getExternalUserId()))
                .orElseThrow(ClinicalDocumentationService::notFound);

        if (write) {
            doctorEligibility.requiresEligibleDoctorProfile(doctor, LocalDate.now(clinicClock));

            if (encounter.getStatus() != EncounterStatus.IN_PROGRESS) {
                throw new BusinessException(ErrorCode.CLINICAL_ENCOUNTER_NOT_IN_PROGRESS);
            }
        }

        return new Context(
                actor,
                doctorId,
                patient,
                encounter,
                encounter.getStatus() != EncounterStatus.COMPLETED
        );
    }

    private void writeAudit(
            Context scope,
            AuditOperation operation,
            String entity,
            UUID id, Instant occurredAt
    ) {
        try {
            clinicalAuditLogRepository.saveAndFlush(ClinicalAuditLog.builder()
                    .patient(scope.patient()).actorUserId(scope.actor()).actorType(AuditActorType.USER)
                    .operation(operation).entityType(entity).entityId(id)
                    .correlationId(UUID.randomUUID()).occurredAt(occurredAt)
                    .build());
        } catch (DataAccessException failure) {
            throw new BusinessException(ErrorCode.CLINICAL_DOCUMENTATION_FAILED);
        }
    }

    private void readAudit(
            Context scope,
            RecordAccessOperation operation,
            String entity,
            UUID id, String purpose
    ) {
        try {
            medicalRecordAccessLogRepository.saveAndFlush(MedicalRecordAccessLog
                    .builder()
                    .patient(scope.patient()).actorUserId(scope.actor()).actorType(AuditActorType.USER)
                    .operation(operation).entityType(entity).entityId(id).purposeCode(purpose)
                    .outcome(RecordAccessOutcome.ALLOWED).correlationId(UUID.randomUUID())
                    .build()
            );
        } catch (DataAccessException failure) {
            throw new BusinessException(ErrorCode.PATIENT_ACCESS_LOG_FAILED);
        }
    }

    private static String safeContent(String content) {
        if (content.indexOf(0) >= 0) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        return content;
    }

    private static long offset(int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        return (long) page * size;
    }

    private static <T> Page<T> page(List<T> rows, int page, int size) {
        return new Page<>(List.copyOf(rows.subList(0, Math.min(size, rows.size()))),
                page, size, rows.size() > size);
    }

    private static BusinessException notFound() {
        return new BusinessException(ErrorCode.ENCOUNTER_NOT_FOUND);
    }

    private record Context(
            UUID actor,
            UUID doctor,
            Patient patient,
            MedicalEncounter encounter,
            boolean allowDrafts
    ) {
    }
}
