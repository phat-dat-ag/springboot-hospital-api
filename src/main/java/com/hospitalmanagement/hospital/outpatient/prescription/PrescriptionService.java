package com.hospitalmanagement.hospital.outpatient.prescription;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.doctor.repository.DoctorRepository;
import com.hospitalmanagement.hospital.doctor.service.DoctorEligibility;
import com.hospitalmanagement.hospital.encounter.service.EncounterAccess;
import com.hospitalmanagement.hospital.logging.ApiTrafficLogging;
import com.hospitalmanagement.hospital.outpatient.OutpatientAuditRepository;
import com.hospitalmanagement.hospital.outpatient.OutpatientEvidenceDigest;
import com.hospitalmanagement.hospital.outpatient.OutpatientRequestLocks;
import com.hospitalmanagement.hospital.outpatient.OutpatientVisitRepository;
import com.hospitalmanagement.hospital.outpatient.OutpatientWriteResult;
import com.hospitalmanagement.hospital.outpatient.prescription.PrescriptionDtos.Create;
import com.hospitalmanagement.hospital.outpatient.prescription.PrescriptionDtos.Discard;
import com.hospitalmanagement.hospital.outpatient.prescription.PrescriptionDtos.Edit;
import com.hospitalmanagement.hospital.outpatient.prescription.PrescriptionDtos.ItemInput;
import com.hospitalmanagement.hospital.outpatient.prescription.PrescriptionDtos.Medication;
import com.hospitalmanagement.hospital.outpatient.prescription.PrescriptionDtos.Prescription;
import com.hospitalmanagement.hospital.outpatient.prescription.PrescriptionDtos.Replace;
import com.hospitalmanagement.hospital.outpatient.prescription.PrescriptionRepository.Header;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareStore;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareStore.RoomState;
import com.hospitalmanagement.hospital.patient.repository.PatientRepository;

import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
class PrescriptionService {
    private static final String ENTITY = "prescriptions";

    private final PrescriptionRepository prescriptionRepository;
    private final RoomCareStore roomCareStore;
    private final OutpatientVisitRepository outpatientVisitRepository;
    private final OutpatientRequestLocks outpatientRequestLocks;
    private final OutpatientAuditRepository outpatientAuditRepository;
    private final EncounterAccess encounterAccess;
    private final PatientRepository patientRepository;
    private final DoctorRepository doctorRepository;
    private final DoctorEligibility doctorEligibility;
    private final ObjectMapper objectMapper;
    private final Clock clinicClock;

    @Transactional(readOnly = true)
    public List<Medication> catalog(String query, UUID after, int size, JwtAuthenticationToken auth) {
        doctor(auth);
        return prescriptionRepository.catalog(query.strip(), after, size);
    }

    @Transactional
    public List<Prescription> list(UUID encounter, UUID after, int size, JwtAuthenticationToken auth) {
        Scope scope = scope(encounter, auth, false);

        outpatientAuditRepository.recordRead(
                scope.actor(), scope.room().patientId(), "medical_encounters", encounter,
                "room_prescriptions_read"
        );

        return prescriptionRepository.list(encounter, after, size).stream()
                .map(prescriptionRepository::details)
                .toList();
    }

    @Transactional
    public Prescription read(UUID encounter, UUID id, JwtAuthenticationToken auth) {
        Scope scope = scope(encounter, auth, false);
        Header header = find(encounter, id);

        outpatientAuditRepository.recordRead(
                scope.actor(), scope.room().patientId(), ENTITY, id, "prescription_read"
        );

        return prescriptionRepository.details(header);
    }

    @Transactional
    public OutpatientWriteResult<Prescription> create(
            UUID encounter, Create request, JwtAuthenticationToken auth
    ) {
        Scope scope = scope(encounter, auth, true);
        String digest = OutpatientEvidenceDigest.sha256(objectMapper.writeValueAsString(request));
        return create(scope, request.requestId(), digest, request.items(), null, null);
    }

    @Transactional
    public Prescription edit(UUID encounter, UUID id, Edit request, JwtAuthenticationToken auth) {
        Scope scope = scope(encounter, auth, true);
        requireInProgress(scope);
        Header header = find(encounter, id);
        requireAuthor(scope, header);
        requireDraft(header, request.expectedRevision());

        prescriptionRepository.replaceItems(id);
        putItems(id, request.items());

        outpatientAuditRepository.recordUpdate(scope.actor(), scope.room().patientId(), ENTITY,
                id, "prescription_draft_edited");

        return prescriptionRepository.details(find(encounter, id));
    }

    @Transactional
    public Prescription sign(UUID encounter, UUID id, int revision, JwtAuthenticationToken auth) {
        Scope scope = scope(encounter, auth, true);
        Header header = find(encounter, id);
        requireAuthor(scope, header);

        if ("signed".equals(header.status()) && header.revision() == revision
                && scope.actor().equals(header.signedBy())) {
            ApiTrafficLogging.businessDecision("PrescriptionService.sign", "replayed");
            return prescriptionRepository.details(header);
        }

        requireInProgress(scope);
        requireDraft(header, revision);

        var items = prescriptionRepository.details(header).items();
        if (items.isEmpty()) {
            throw new BusinessException(ErrorCode.PRESCRIPTION_EMPTY);
        }
        for (var item : items) {
            if (item.medication() == null) {
                throw new BusinessException(ErrorCode.PRESCRIPTION_CONFLICT);
            }
            prescriptionRepository.medication(item.medication().id())
                    .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
        }

        sign(scope, id);

        return prescriptionRepository.details(find(encounter, id));
    }

    @Transactional
    public Prescription discard(UUID encounter, UUID id, Discard request, JwtAuthenticationToken auth) {
        Scope scope = scope(encounter, auth, true);
        String roomStatus = scope.room().progress().status();

        if (!"paused".equals(roomStatus) && !"left_during_care".equals(roomStatus)) {
            requireInProgress(scope);
        }

        Header header = find(encounter, id);
        requireDraft(header, request.expectedRevision());

        changeStatus(scope, header, "cancelled", cleanReason(request.reason()));

        return prescriptionRepository.details(find(encounter, id));
    }

    @Transactional
    public OutpatientWriteResult<Prescription> replace(
            UUID encounter, UUID id, Replace request, JwtAuthenticationToken auth
    ) {
        Scope scope = scope(encounter, auth, true);
        String reason = cleanReason(request.reason());
        String digest = OutpatientEvidenceDigest.sha256(
                id + ":" + objectMapper.writeValueAsString(request)
        );
        return create(scope, request.requestId(), digest, request.items(), id, reason);
    }

    private OutpatientWriteResult<Prescription> create(
            Scope scope, UUID id, String digest, List<ItemInput> items, UUID supersedes, String reason
    ) {
        UUID encounter = scope.room().progress().encounterId();
        outpatientRequestLocks.lockRequest("room-prescription", id.toString());

        var previous = prescriptionRepository.find(encounter, id);
        if (previous.isPresent()) {
            Header original = previous.get();
            requireAuthor(scope, original);
            if (!Objects.equals(digest, original.digest())) {
                throw new BusinessException(ErrorCode.OUTPATIENT_REQUEST_CONFLICT);
            }
            ApiTrafficLogging.businessDecision("PrescriptionService.create", "replayed");
            return new OutpatientWriteResult<>(prescriptionRepository.details(original), true);
        }

        requireInProgress(scope);
        if (supersedes != null) {
            Header original = find(encounter, supersedes);
            requireAuthor(scope, original);
            if (!"signed".equals(original.status())) {
                throw new BusinessException(ErrorCode.PRESCRIPTION_CONFLICT);
            }
            changeStatus(scope, original, "superseded", reason);
        }

        if (!prescriptionRepository.insert(id, encounter, scope.doctor(), digest, supersedes, reason)) {
            throw new BusinessException(ErrorCode.OUTPATIENT_REQUEST_CONFLICT);
        }
        putItems(id, items);

        prescriptionRepository.history(id, null, "draft", scope.actor(), "prescription_created");
        outpatientAuditRepository.recordCreation(scope.actor(), scope.room().patientId(), ENTITY,
                id, "prescription_created");

        if (supersedes != null) {
            sign(scope, id);
        }

        return new OutpatientWriteResult<>(
                prescriptionRepository.details(find(encounter, id)),
                false
        );
    }

    private void putItems(UUID id, List<ItemInput> items) {
        int number = 1;
        for (ItemInput item : items) {
            if (item.startsOn() != null && item.endsOn() != null
                    && item.endsOn().isBefore(item.startsOn())) {
                throw new BusinessException(ErrorCode.INVALID_REQUEST);
            }
            for (String text : new String[]{
                    item.dosage(), item.administrationRoute(), item.frequency(),
                    item.quantityUnit(), item.instructions()
            }) {
                if (text != null && text.indexOf(0) >= 0) {
                    throw new BusinessException(ErrorCode.INVALID_REQUEST);
                }
            }

            Medication medication = prescriptionRepository.medication(item.medicationId())
                    .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
            prescriptionRepository.insertItem(id, number, medication, item);
            number++;
        }
    }

    private void sign(Scope scope, UUID id) {
        prescriptionRepository.sign(id, scope.actor());
        prescriptionRepository.history(id, "draft", "signed", scope.actor(), "prescription_signed");
        outpatientAuditRepository.recordSignature(scope.actor(), scope.room().patientId(), ENTITY,
                id, "prescription_signed");
    }

    private void changeStatus(Scope scope, Header header, String status, String reason) {
        prescriptionRepository.changeStatus(header.id(), status, reason);
        prescriptionRepository.history(header.id(), header.status(), status, scope.actor(), reason);
        outpatientAuditRepository.recordUpdate(scope.actor(), scope.room().patientId(), ENTITY,
                header.id(), "prescription_" + status);
    }

    private Scope scope(UUID encounter, JwtAuthenticationToken auth, boolean write) {
        UUID actor = EncounterAccess.actorId(auth);
        UUID doctor = doctor(auth);

        RoomState initial = roomCareStore.findEncounter(encounter, false)
                .orElseThrow(() -> new BusinessException(ErrorCode.ENCOUNTER_NOT_FOUND));

        outpatientVisitRepository.lockVisit(initial.progress().ticket().visitId(), write);

        RoomState room = roomCareStore.findEncounter(encounter, write)
                .filter(state -> doctor.equals(state.progress().doctorId()))
                .orElseThrow(() -> new BusinessException(ErrorCode.ENCOUNTER_NOT_FOUND));

        if (write) {
            patientRepository.findByIdForUpdate(room.patientId())
                    .filter(patient -> patient.getDeletedAt() == null)
                    .orElseThrow(() -> new BusinessException(ErrorCode.ENCOUNTER_NOT_FOUND));
        } else if (!roomCareStore.hasChartAccessState(encounter)) {
            throw new BusinessException(ErrorCode.ENCOUNTER_NOT_FOUND);
        }

        var profileRecord = write
                ? doctorRepository.findByIdForUpdate(doctor)
                : doctorRepository.findById(doctor);
        var profile = profileRecord
                .filter(item -> actor.equals(item.getExternalUserId()))
                .orElseThrow(() -> new BusinessException(ErrorCode.ENCOUNTER_DOCTOR_UNAVAILABLE));
        doctorEligibility.requiresEligibleDoctorProfile(profile, LocalDate.now(clinicClock));

        return new Scope(actor, doctor, room);
    }

    private UUID doctor(JwtAuthenticationToken auth) {
        EncounterAccess.requireRole(auth, "ROLE_DOCTOR");
        return encounterAccess.requireActiveDoctor(EncounterAccess.actorId(auth));
    }

    private Header find(UUID encounter, UUID id) {
        return prescriptionRepository.find(encounter, id)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
    }

    private static void requireAuthor(Scope scope, Header header) {
        if (!scope.doctor().equals(header.doctor())) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }
    }

    private static void requireDraft(Header header, int revision) {
        if (!"draft".equals(header.status()) || revision != header.revision()) {
            throw new BusinessException(ErrorCode.PRESCRIPTION_CONFLICT);
        }
    }

    private static void requireInProgress(Scope scope) {
        if (!"in_progress".equals(scope.room().progress().status())
                || !"serving".equals(scope.room().progress().ticket().status())) {
            throw new BusinessException(ErrorCode.CLINICAL_ENCOUNTER_NOT_IN_PROGRESS);
        }
    }

    private static String cleanReason(String reason) {
        if (reason.indexOf(0) >= 0) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        return reason.strip();
    }

    private record Scope(
            UUID actor,

            UUID doctor,

            RoomState room
    ) {
    }
}
