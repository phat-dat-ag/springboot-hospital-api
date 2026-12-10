package com.hospitalmanagement.hospital.outpatient.finalization;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.common.response.APIError;
import com.hospitalmanagement.hospital.doctor.repository.DoctorRepository;
import com.hospitalmanagement.hospital.doctor.service.DoctorEligibility;
import com.hospitalmanagement.hospital.encounter.service.EncounterAccess;
import com.hospitalmanagement.hospital.logging.ApiTrafficLogging;
import com.hospitalmanagement.hospital.outpatient.CashierAssignmentRepository;
import com.hospitalmanagement.hospital.outpatient.OutpatientAuditRepository;
import com.hospitalmanagement.hospital.outpatient.OutpatientEvidenceDigest;
import com.hospitalmanagement.hospital.outpatient.OutpatientVisitRepository;
import com.hospitalmanagement.hospital.outpatient.OutpatientVisitRepository.VisitState;
import com.hospitalmanagement.hospital.outpatient.OutpatientWriteResult;
import com.hospitalmanagement.hospital.outpatient.finalization.FinalizationDtos.Blocker;
import com.hospitalmanagement.hospital.outpatient.finalization.FinalizationDtos.Confirm;
import com.hospitalmanagement.hospital.outpatient.finalization.FinalizationDtos.Evidence;
import com.hospitalmanagement.hospital.outpatient.finalization.FinalizationDtos.FinalizedVisit;
import com.hospitalmanagement.hospital.outpatient.finalization.FinalizationDtos.Review;
import com.hospitalmanagement.hospital.outpatient.finalization.FinalizationDtos.RoomOutcome;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareStore;
import com.hospitalmanagement.hospital.patient.repository.PatientRepository;

import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class FinalizationService {
    private static final String ENTITY = "outpatient_finalizations";

    private final OutpatientVisitRepository outpatientVisitRepository;
    private final OutpatientAuditRepository outpatientAuditRepository;
    private final FinalizationRepository finalizationRepository;
    private final RoomCareStore roomCareStore;
    private final CashierAssignmentRepository cashierAssignmentRepository;
    private final DoctorRepository doctorRepository;
    private final DoctorEligibility doctorEligibility;
    private final PatientRepository patientRepository;
    private final EncounterAccess encounterAccess;
    private final Clock clinicClock;
    private final ObjectMapper objectMapper;

    @Transactional
    public Review review(UUID visitId, JwtAuthenticationToken auth) {
        UUID actor = EncounterAccess.actorId(auth);
        UUID doctor = EncounterAccess.hasRole(auth, "ROLE_DOCTOR")
                ? doctor(auth, actor)
                : null;

        VisitState visit = paidVisit(visitId, false);
        List<RoomOutcome> rooms = finalizationRepository.outcomes(visitId);
        RoomOutcome responsible = responsibleRoom(rooms);
        requireReviewAccess(visit, rooms, actor, doctor, auth);

        var stored = finalizationRepository.find(visitId);
        boolean clinical = doctor != null && responsible != null
                && doctor.equals(responsible.doctorId());
        if (stored.isPresent()) {
            var signed = stored.get().view();
            clinical = doctor != null && doctor.equals(signed.physicianId())
                    && signed.signedBy().equals(actor);
            Evidence evidence = clinical && signed.evidence() != null
                    ? signed.evidence()
                    : operationalEvidence(rooms);

            if (clinical) {
                auditRead(visit, actor, "signed_finalization_reviewed");
            }

            return new Review(
                    visitId,
                    signed.responsibleEncounterId(),
                    signed.physicianId(),
                    true,
                    false,
                    null,
                    List.of(),
                    evidence
            );
        }

        List<Blocker> blockers = blockers(visitId, rooms, responsible);
        Evidence evidence = clinical
                ? new Evidence(rooms, finalizationRepository.evidence(visitId))
                : operationalEvidence(rooms);

        if (clinical) {
            auditRead(visit, actor, "outpatient_finalization_reviewed");
        } else {
            blockers = operationalBlockers(blockers);
        }

        String token = clinical ? reviewToken(visitId, evidence, blockers) : null;
        return new Review(
                visitId,
                responsible == null ? null : responsible.encounterId(),
                responsible == null ? null : responsible.doctorId(),
                false,
                clinical && blockers.isEmpty(),
                token,
                blockers,
                evidence
        );
    }

    @Transactional
    public OutpatientWriteResult<FinalizedVisit> confirm(
            UUID visitId, Confirm request, JwtAuthenticationToken auth
    ) {
        UUID actor = EncounterAccess.actorId(auth);
        UUID doctor = doctor(auth, actor);

        if (request.conclusion().indexOf(0) >= 0) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        String conclusion = request.conclusion().strip();

        VisitState visit = paidVisit(visitId, true);

        var committed = finalizationRepository.find(visitId);
        if (committed.isPresent()) {
            var stored = committed.get();
            requireSigner(stored.view(), actor, doctor);
            if (request.requestId().equals(stored.requestId())
                    && request.reviewToken().equals(stored.reviewToken())
                    && conclusion.equals(stored.view().conclusion())) {
                auditRead(visit, actor, "outpatient_finalization_replayed");
                ApiTrafficLogging.businessDecision("FinalizationService.confirm", "replayed");
                return new OutpatientWriteResult<>(stored.view(), true);
            }
            throw new BusinessException(ErrorCode.OUTPATIENT_FINALIZATION_CONFLICT);
        }

        List<RoomOutcome> rooms = finalizationRepository.outcomes(visitId);
        RoomOutcome responsible = responsibleRoom(rooms);
        if (responsible == null || responsible.doctorId() == null) {
            requireAssigned(rooms, doctor);
            throw blocked(operationalBlockers(blockers(visitId, rooms, responsible)));
        }
        if (!doctor.equals(responsible.doctorId())) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ACCESS_DENIED);
        }

        patientRepository.findByIdForUpdate(visit.patientId())
                .filter(patient -> patient.getDeletedAt() == null)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
        var profile = doctorRepository.findByIdForUpdate(doctor)
                .filter(item -> actor.equals(item.getExternalUserId()))
                .orElseThrow(() -> new BusinessException(ErrorCode.ENCOUNTER_DOCTOR_UNAVAILABLE));
        doctorEligibility.requiresEligibleDoctorProfile(profile, LocalDate.now(clinicClock));

        List<Blocker> blockers = blockers(visitId, rooms, responsible);
        if (!blockers.isEmpty()) {
            throw blocked(blockers);
        }

        Evidence evidence = new Evidence(rooms, finalizationRepository.evidence(visitId));
        String snapshot = objectMapper.writeValueAsString(evidence);
        String token = reviewToken(visitId, evidence, blockers);
        if (!request.reviewToken().equals(token)) {
            throw new BusinessException(ErrorCode.OUTPATIENT_REVIEW_STALE);
        }

        finalizationRepository.insert(
                visitId,
                responsible.encounterId(),
                doctor,
                actor,
                request.requestId(),
                token,
                conclusion,
                snapshot
        );
        outpatientAuditRepository.recordSignature(actor, visit.patientId(), ENTITY,
                visitId, "outpatient_visit_finalized");

        return new OutpatientWriteResult<>(
                finalizationRepository.find(visitId).orElseThrow().view(),
                false
        );
    }

    @Transactional
    public FinalizedVisit history(UUID visitId, JwtAuthenticationToken auth) {
        UUID actor = EncounterAccess.actorId(auth);
        UUID doctor = doctor(auth, actor);

        VisitState visit = paidVisit(visitId, false);
        var stored = finalizationRepository.find(visitId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
        requireSigner(stored.view(), actor, doctor);

        auditRead(visit, actor, "outpatient_finalization_read");
        return stored.view();
    }

    private VisitState paidVisit(UUID visit, boolean write) {
        outpatientVisitRepository.lockVisit(visit, write);
        var state = outpatientVisitRepository.findVisit(visit, false)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
        if (!finalizationRepository.isPaid(visit)) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        return state;
    }

    private void requireReviewAccess(
            VisitState visit, List<RoomOutcome> rooms, UUID actor, UUID doctor,
            JwtAuthenticationToken auth
    ) {
        if (doctor != null) {
            requireAssigned(rooms, doctor);
            return;
        }
        EncounterAccess.requireRole(auth, "ROLE_STAFF");
        if (!visit.registrar().equals(actor) && !cashierAssignmentRepository.isCashier(actor, false)
                && !roomCareStore.canReadAsOperator(visit.id(), actor)) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ACCESS_DENIED);
        }
    }

    private static void requireAssigned(List<RoomOutcome> rooms, UUID doctor) {
        if (rooms.stream().noneMatch(room -> doctor.equals(room.doctorId()))) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }
    }

    private static void requireSigner(FinalizedVisit visit, UUID actor, UUID doctor) {
        if (!actor.equals(visit.signedBy()) || !doctor.equals(visit.physicianId())) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }
    }

    private UUID doctor(JwtAuthenticationToken auth, UUID actor) {
        EncounterAccess.requireRole(auth, "ROLE_DOCTOR");
        return encounterAccess.requireActiveDoctor(actor);
    }

    private List<Blocker> blockers(UUID visit, List<RoomOutcome> rooms, RoomOutcome responsible) {
        List<Blocker> blockers = new ArrayList<>();
        for (RoomOutcome room : rooms) {
            if (!room.resolved()) {
                blockers.add(new Blocker("ROOM_UNRESOLVED", room.encounterId()));
            }
        }

        roomCareStore.unresolvedForVisit(visit).forEach(order ->
                blockers.add(new Blocker("ANCILLARY_RESULTS_PENDING", order.id(), order.action()))
        );
        blockers.addAll(finalizationRepository.drafts(visit));
        blockers.addAll(finalizationRepository.pendingCorrections(visit));

        if (responsible == null) {
            blockers.add(new Blocker("RESPONSIBLE_ROOM_UNDETERMINED", null));
        } else if (responsible.doctorId() == null) {
            blockers.add(new Blocker("RESPONSIBLE_DOCTOR_UNASSIGNED", responsible.encounterId()));
        } else if (!eligible(responsible.doctorId())) {
            blockers.add(new Blocker(
                    "RESPONSIBLE_DOCTOR_UNAVAILABLE",
                    responsible.encounterId(),
                    "restore_responsible_doctor_eligibility_or_wait_for_signer"
            ));
        }
        if (rooms.stream().allMatch(RoomOutcome::resolved)
                && rooms.stream().noneMatch(room -> "completed".equals(room.status())
                || room.departed())) {
            blockers.add(new Blocker("NO_COMPLETED_ROOM", null));
        }
        return List.copyOf(blockers);
    }

    private boolean eligible(UUID doctor) {
        var profile = doctorRepository.findById(doctor)
                .filter(item -> item.getDeletedAt() == null && item.getExternalUserId() != null)
                .filter(item -> item.getLicenseExpiresOn() == null
                        || !item.getLicenseExpiresOn().isBefore(LocalDate.now(clinicClock)));

        try {
            return profile.isPresent()
                    && doctorEligibility.hasEligibleDoctorAccount(profile.get().getExternalUserId());
        } catch (BusinessException failure) {
            return false;
        }
    }

    private static RoomOutcome responsibleRoom(List<RoomOutcome> rooms) {
        var completed = rooms.stream()
                .filter(room -> "completed".equals(room.status()))
                .filter(room -> Objects.nonNull(room.resolutionRevision()))
                .max(Comparator.comparing(RoomOutcome::resolutionRevision));

        if (completed.isPresent()) {
            return completed.get();
        }

        var departure = rooms.stream()
                .filter(RoomOutcome::departed)
                .max(Comparator.comparing(RoomOutcome::resolutionRevision));
        if (departure.isPresent()) {
            return departure.get();
        }

        var open = rooms.stream().filter(room -> !room.resolved()).toList();

        return open.size() == 1 ? open.get(0) : null;
    }

    private static Evidence operationalEvidence(List<RoomOutcome> rooms) {
        return new Evidence(rooms.stream().map(RoomOutcome::withoutClinicalText).toList(), List.of());
    }

    private static List<Blocker> operationalBlockers(List<Blocker> blockers) {
        return blockers.stream()
                .map(blocker -> new Blocker(blocker.code(), null, blocker.action()))
                .toList();
    }

    private String reviewToken(UUID visit, Evidence evidence, List<Blocker> blockers) {
        String snapshot = objectMapper.writeValueAsString(evidence);

        if (!blockers.isEmpty()) {
            snapshot += ":" + objectMapper.writeValueAsString(blockers);
        }

        return OutpatientEvidenceDigest.sha256(visit + ":" + snapshot);
    }

    private void auditRead(VisitState visit, UUID actor, String purpose) {
        outpatientAuditRepository.recordRead(actor, visit.patientId(), ENTITY, visit.id(), purpose);
    }

    private static BusinessException blocked(List<Blocker> blockers) {
        var details = blockers.stream().map(blocker -> new APIError.ErrorDetail(
                "visit", blocker.code(),
                blocker.resourceId() == null ? blocker.code() : blocker.resourceId().toString()
        )).toList();
        return new BusinessException(ErrorCode.OUTPATIENT_FINALIZATION_BLOCKED, new APIError(details));
    }
}
