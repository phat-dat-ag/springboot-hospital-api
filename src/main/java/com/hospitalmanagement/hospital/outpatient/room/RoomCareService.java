package com.hospitalmanagement.hospital.outpatient.room;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.common.response.APIError;
import com.hospitalmanagement.hospital.doctor.entity.Doctor;
import com.hospitalmanagement.hospital.doctor.repository.DoctorRepository;
import com.hospitalmanagement.hospital.doctor.service.DoctorEligibility;
import com.hospitalmanagement.hospital.encounter.repository.MedicalEncounterRepository;
import com.hospitalmanagement.hospital.encounter.service.CompletionRequirements;
import com.hospitalmanagement.hospital.encounter.service.EncounterAccess;
import com.hospitalmanagement.hospital.logging.ApiTrafficLogging;
import com.hospitalmanagement.hospital.outpatient.CashierAssignmentRepository;
import com.hospitalmanagement.hospital.outpatient.OutpatientAuditRepository;
import com.hospitalmanagement.hospital.outpatient.OutpatientRequestLocks;
import com.hospitalmanagement.hospital.outpatient.OutpatientTicketRepository;
import com.hospitalmanagement.hospital.outpatient.OutpatientVisitRepository;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareDtos.AssignedRoomPage;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareDtos.AssignDoctor;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareDtos.DepartRoom;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareDtos.PauseRoom;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareDtos.QueuePage;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareDtos.RoomAction;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareDtos.RoomProgress;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareDtos.RoomTicket;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareDtos.VisitProgress;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareStore.RoomState;
import com.hospitalmanagement.hospital.patient.repository.PatientRepository;

import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class RoomCareService {
    private final RoomCareStore roomCareStore;
    private final EncounterAccess encounterAccess;
    private final DoctorRepository doctorRepository;
    private final DoctorEligibility doctorEligibility;
    private final MedicalEncounterRepository medicalEncounterRepository;
    private final PatientRepository patientRepository;
    private final Clock clinicClock;
    private final OutpatientRequestLocks outpatientRequestLocks;
    private final OutpatientAuditRepository outpatientAuditRepository;
    private final CashierAssignmentRepository cashierAssignmentRepository;
    private final OutpatientVisitRepository outpatientVisitRepository;
    private final OutpatientTicketRepository outpatientTicketRepository;

    @Transactional
    public AssignedRoomPage assignedRooms(
            UUID after,
            int size,
            JwtAuthenticationToken authentication
    ) {
        EncounterAccess.requireRole(authentication, "ROLE_DOCTOR");

        UUID actor = EncounterAccess.actorId(authentication);
        UUID doctor = encounterAccess.requireActiveDoctor(actor);

        var rows = roomCareStore.assignedRooms(doctor, after, size + 1);

        var rooms = rows.stream().limit(size).map(row -> {
            RoomProgress progress = row.progress();

            outpatientAuditRepository.recordRead(
                    actor,
                    row.patientId(),
                    "medical_encounters",
                    progress.encounterId(),
                    "assigned_room_worklist_read"
            );

            return progress;
        }).toList();

        UUID next = rows.size() > size ? rooms.get(size - 1).encounterId() : null;

        return new AssignedRoomPage(rooms, next);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public QueuePage queue(
            UUID room,
            LocalDate date,
            long after,
            int size,
            UUID actor
    ) {
        requireOperator(room, actor, false);

        LocalDate scope = Objects.requireNonNullElseGet(date, () -> LocalDate.now(clinicClock));

        List<RoomTicket> rows = roomCareStore.activeTickets(room, scope, after, size + 1);

        if (rows.size() <= size) {
            return new QueuePage(rows, null);
        }

        return new QueuePage(
                List.copyOf(rows.subList(0, size)),
                rows.get(size - 1).number()
        );
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<RoomTicket> current(UUID room, UUID actor) {
        requireOperator(room, actor, false);

        return roomCareStore.current(room);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public RoomTicket ticket(UUID room, UUID ticket, UUID actor) {
        requireOperator(room, actor, false);

        return requireTicket(room, ticket).progress().ticket();
    }

    @Transactional
    public Optional<RoomTicket> call(UUID room, UUID request, UUID actor) {
        lockRoom(room);
        requireOperator(room, actor, true);
        outpatientRequestLocks.lockRequest("room-call", request.toString());

        var previous = roomCareStore.findCall(request);

        if (previous.isPresent()) {
            var original = previous.get();

            if (!original.actor().equals(actor)) {
                throw new BusinessException(ErrorCode.OUTPATIENT_REQUEST_CONFLICT);
            }

            RoomTicket replay = roomCareStore.findTicket(room, original.ticketId())
                    .orElseThrow(() -> new BusinessException(ErrorCode.OUTPATIENT_REQUEST_CONFLICT))
                    .progress().ticket();
            ApiTrafficLogging.businessDecision("RoomCareService.call", "replayed");
            return Optional.of(replay);
        }

        requireVacant(room);

        var next = roomCareStore.next(room, LocalDate.now(clinicClock));

        if (next.isEmpty()) {
            ApiTrafficLogging.businessDecision("RoomCareService.call", "queue_empty");
            return Optional.empty();
        }

        RoomState state = lockCare(next.get());
        requireScheduledTicket(state, "waiting");
        RoomTicket ticket = transition(state, "serving", actor, "room_called");
        roomCareStore.recordCall(request, ticket.id(), actor);

        return Optional.of(ticket);
    }

    @Transactional
    public RoomTicket changeTicket(
            UUID room,
            UUID ticket,
            Instant expectedChangedAt,
            boolean recover,
            UUID actor
    ) {
        lockRoom(room);
        requireOperator(room, actor, true);

        RoomState state = lockCare(requireTicket(room, ticket));
        requireScheduledTicket(state, recover ? "missed" : "serving");

        if (!state.progress().ticket().changedAt().equals(expectedChangedAt)) {
            throw new BusinessException(ErrorCode.OUTPATIENT_TICKET_STATE);
        }

        if (recover) {
            requireVacant(room);
            requirePatientAvailable(state);

            return transition(state, "serving", actor, "room_missed_recovered");
        }

        return transition(state, "missed", actor, "room_patient_absent");
    }

    @Transactional
    public RoomProgress assign(UUID encounter, AssignDoctor request, UUID actor) {
        RoomState initial = requireEncounter(encounter);
        UUID room = initial.progress().room().id();
        requireOperator(room, actor, false);

        UUID account = doctorRepository.findActiveAccountById(request.doctorId())
                .orElseThrow(() -> new BusinessException(ErrorCode.ENCOUNTER_DOCTOR_UNAVAILABLE));
        doctorEligibility.requiresEligibleDoctorAccount(account);

        lockRoom(room);
        requireOperator(room, actor, true);
        RoomState state = lockCare(initial);
        RoomProgress current = state.progress();

        if (current.resolvedAt() != null
                || "paused".equals(current.status())
                || !current.updatedAt().equals(request.expectedUpdatedAt())
        ) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ROOM_STATE);
        }

        requireEligibleProfile(request.doctorId(), account);

        if (!request.doctorId().equals(current.doctorId())) {
            roomCareStore.assignDoctor(state, request.doctorId(), actor);
            audit(state, actor, "room_doctor_assigned");
        }

        return requireEncounter(encounter).progress();
    }

    @Transactional
    public RoomProgress staffAction(
            UUID encounter,
            RoomAction action,
            String reason,
            UUID actor
    ) {
        RoomState initial = requireEncounter(encounter);
        UUID room = initial.progress().room().id();
        lockRoom(room);
        requireOperator(room, actor, true);

        RoomState state = lockCare(initial);

        switch (action) {
            case ARRIVE -> {
                requireScheduledTicket(state, "serving");

                requirePatientAvailable(state);

                roomCareStore.recordAttendingStaff(state, actor);
                roomCareStore.changeStatus(state, "arrived", actor, null);

                audit(state, actor, "room_arrived");
            }
            case SKIP -> {
                if (reason == null || reason.strip().isEmpty() || reason.indexOf(0) >= 0) {
                    throw new BusinessException(ErrorCode.INVALID_REQUEST);
                }

                if (state.progress().resolvedAt() != null || state.progress().startedAt() != null
                        || !List.of("waiting", "missed", "serving")
                        .contains(state.progress().ticket().status())
                ) {
                    throw new BusinessException(ErrorCode.OUTPATIENT_ROOM_STATE);
                }

                requireAncillaryResolved(encounter, false);
                requirePrescriptionsResolved(encounter);
                roomCareStore.changeStatus(state, "skipped", actor, reason.strip());
                transition(state, "cancelled", actor, "room_skipped_patient_request");
                audit(state, actor, "room_skipped_patient_request");
            }
            default -> throw new BusinessException(ErrorCode.OUTPATIENT_ACCESS_DENIED);
        }

        return requireEncounter(encounter).progress();
    }

    @Transactional
    public RoomProgress depart(
            UUID encounter,
            DepartRoom request,
            JwtAuthenticationToken authentication
    ) {
        UUID actor = EncounterAccess.actorId(authentication);

        String reason = departureText(request.reason());
        String clinicalNote = departureText(request.clinicalNote());

        RoomState state = lockAssignedCare(encounter, actor, authentication);
        RoomProgress current = state.progress();

        if ("left_during_care".equals(current.status())
                && actor.equals(state.resolvedBy())
                && reason.equals(state.resolutionReason())
                && clinicalNote.equals(state.departureNote())
        ) {
            return current;
        }

        boolean active = "in_progress".equals(current.status())
                && "serving".equals(current.ticket().status());
        boolean paused = "paused".equals(current.status())
                && "paused".equals(current.ticket().status());

        if (current.startedAt() == null || !(active || paused)) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ROOM_STATE);
        }

        roomCareStore.recordDeparture(state, actor, reason, clinicalNote);
        transition(state, "cancelled", actor, "room_left_during_care");
        audit(state, actor, "room_left_during_care");

        return requireEncounter(encounter).progress();
    }

    private static String departureText(String value) {
        if (value == null || value.isBlank() || value.indexOf(0) >= 0) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        return value.strip();
    }

    @Transactional
    public RoomProgress pause(
            UUID encounter,
            PauseRoom request,
            JwtAuthenticationToken authentication
    ) {
        UUID actor = EncounterAccess.actorId(authentication);

        RoomState state = lockAssignedCare(encounter, actor, authentication);
        RoomProgress current = state.progress();

        requireStatus(current, "in_progress");
        requireServing(current);

        UUID history = roomCareStore.changeStatus(
                state,
                "paused",
                actor,
                "room_awaiting_results"
        );

        int recorded = roomCareStore.recordAwaitedOrders(
                encounter,
                history,
                request.orderIds()
        );

        if (recorded != request.orderIds().size()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        RoomProgress paused = requireEncounter(encounter).progress();

        if (paused.awaitedResults().readyToResume()) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ROOM_STATE);
        }

        transition(state, "paused", actor, "room_awaiting_results");
        audit(state, actor, "room_awaiting_results");

        return requireEncounter(encounter).progress();
    }

    @Transactional
    public RoomProgress doctorAction(
            UUID encounter,
            RoomAction action,
            JwtAuthenticationToken authentication
    ) {
        UUID actor = EncounterAccess.actorId(authentication);
        RoomState state = lockAssignedCare(encounter, actor, authentication);
        RoomProgress current = state.progress();

        requireServing(current);

        switch (action) {
            case START -> {
                requireStatus(current, "arrived");
                roomCareStore.changeStatus(state, "in_progress", actor, null);
                audit(state, actor, "room_started");
            }
            case COMPLETE -> {
                requireStatus(current, "in_progress");
                requireAncillaryResolved(encounter, true);
                requirePrescriptionsResolved(encounter);
                CompletionRequirements.require(
                        medicalEncounterRepository, encounter, current.startedAt(), state.conclusion(),
                        clinicClock.instant()
                );
                roomCareStore.changeStatus(state, "completed", actor, null);
                transition(state, "served", actor, "room_completed");
                audit(state, actor, "room_completed");
            }
            default -> throw new BusinessException(ErrorCode.OUTPATIENT_ACCESS_DENIED);
        }

        return requireEncounter(encounter).progress();
    }

    @Transactional
    public RoomProgress resume(
            UUID encounter,
            List<UUID> acknowledgedCancellations,
            JwtAuthenticationToken authentication
    ) {
        UUID actor = EncounterAccess.actorId(authentication);

        RoomState state = lockAssignedCare(encounter, actor, authentication);
        RoomProgress current = state.progress();

        requireStatus(current, "paused");

        if (
                !"paused".equals(current.ticket().status())
                        || current.awaitedResults() == null
        ) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ROOM_STATE);
        }

        requireVacant(current.room().id());
        requirePatientAvailable(state);
        requireNoPendingResults(current.awaitedResults().pendingOrderIds());

        var cancelled = current.awaitedResults().cancelledOrderIds();

        if (cancelled.size() != acknowledgedCancellations.size()
                || !Set.copyOf(cancelled).equals(Set.copyOf(acknowledgedCancellations))
        ) {
            if (acknowledgedCancellations.isEmpty()) {
                requireNoPendingResults(cancelled);
            }

            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        String reason = cancelled.isEmpty()
                ? "room_resumed"
                : "room_resumed_after_cancellation";

        roomCareStore.changeStatus(state, "in_progress", actor, reason);

        transition(state, "serving", actor, reason);
        audit(state, actor, reason);

        return requireEncounter(encounter).progress();
    }

    private RoomState lockAssignedCare(
            UUID encounter,
            UUID actor,
            JwtAuthenticationToken authentication
    ) {
        EncounterAccess.requireRole(authentication, "ROLE_DOCTOR");
        UUID doctor = encounterAccess.requireActiveDoctor(actor);
        RoomState initial = requireEncounter(encounter);

        lockRoom(initial.progress().room().id());

        RoomState state = lockCare(initial);

        if (!doctor.equals(state.progress().doctorId())) {
            throw new BusinessException(ErrorCode.ENCOUNTER_NOT_FOUND);
        }

        requireEligibleProfile(doctor, actor);

        return state;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public VisitProgress progress(UUID visitId, JwtAuthenticationToken authentication) {
        UUID actor = EncounterAccess.actorId(authentication);

        var visit = outpatientVisitRepository.findVisit(visitId, false)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
        var progress = roomCareStore.progress(visitId);

        if (progress.isEmpty()) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }

        if (EncounterAccess.hasRole(authentication, "ROLE_STAFF")) {
            if (!visit.registrar().equals(actor) && !cashierAssignmentRepository.isCashier(actor, false)
                    && !roomCareStore.canReadAsOperator(visitId, actor)
            ) {
                throw new BusinessException(ErrorCode.OUTPATIENT_ACCESS_DENIED);
            }
        } else {
            EncounterAccess.requireRole(authentication, "ROLE_DOCTOR");
            UUID doctor = encounterAccess.requireActiveDoctor(actor);

            boolean assigned = progress.stream().anyMatch(room -> doctor.equals(room.doctorId())
                    && ("arrived".equals(room.status()) || room.startedAt() != null));

            if (!assigned) {
                throw new BusinessException(ErrorCode.ENCOUNTER_NOT_FOUND);
            }
        }

        return new VisitProgress(visitId, progress);
    }

    private RoomState lockCare(RoomState initial) {
        outpatientVisitRepository.lockVisit(initial.progress().ticket().visitId(), true);
        RoomState current = roomCareStore.findEncounter(initial.progress().encounterId(), true)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));

        patientRepository.findByIdForUpdate(current.patientId())
                .filter(patient -> patient.getDeletedAt() == null)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));

        return current;
    }

    private void lockRoom(UUID room) {
        outpatientRequestLocks.lockRequest("room-queue", room.toString());
    }

    private RoomState requireEncounter(UUID id) {
        return roomCareStore.findEncounter(id, false)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
    }

    private RoomState requireTicket(UUID room, UUID id) {
        return roomCareStore.findTicket(room, id)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
    }

    private void requireOperator(UUID room, UUID actor, boolean lock) {
        if (!roomCareStore.isOperator(room, actor, lock)) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ACCESS_DENIED);
        }
    }

    private void requireVacant(UUID room) {
        if (roomCareStore.isOccupied(room)) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ROOM_BUSY);
        }
    }

    private void requirePatientAvailable(RoomState state) {
        if (roomCareStore.hasOtherActiveCare(
                state.patientId(),
                state.progress().encounterId())
        ) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ROOM_STATE);
        }
    }

    private void requireServing(RoomProgress progress) {
        if (!"serving".equals(progress.ticket().status())) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ROOM_STATE);
        }
    }

    private void requireEligibleProfile(UUID doctorId, UUID account) {
        Doctor doctor = doctorRepository.findByIdForUpdate(doctorId)
                .filter(profile -> account.equals(profile.getExternalUserId()))
                .orElseThrow(() -> new BusinessException(ErrorCode.ENCOUNTER_DOCTOR_UNAVAILABLE));
        doctorEligibility.requiresEligibleDoctorProfile(doctor, LocalDate.now(clinicClock));
    }

    private void requireScheduledTicket(RoomState state, String ticketStatus) {
        if (!"scheduled".equals(state.progress().status())
                || !ticketStatus.equals(state.progress().ticket().status())
        ) {
            throw new BusinessException(ErrorCode.OUTPATIENT_TICKET_STATE);
        }
    }

    private void requireStatus(RoomProgress room, String expected) {
        if (!expected.equals(room.status())) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ROOM_STATE);
        }
    }

    private void requireAncillaryResolved(
            UUID encounter,
            boolean requiredOnly
    ) {
        requireNoPendingResults(roomCareStore.unresolved(encounter, requiredOnly));
    }

    private void requireNoPendingResults(List<UUID> pending) {
        if (!pending.isEmpty()) {
            var details = pending.stream()
                    .map(id -> new APIError.ErrorDetail(
                            "orderId", "ANCILLARY_ORDER_PENDING", id.toString()
                    ))
                    .toList();

            throw new BusinessException(
                    ErrorCode.ANCILLARY_RESULTS_PENDING,
                    new APIError(details)
            );
        }
    }

    private void requirePrescriptionsResolved(UUID encounter) {
        var drafts = roomCareStore.prescriptionDrafts(encounter);
        if (!drafts.isEmpty()) {
            var details = drafts.stream().map(id -> new APIError.ErrorDetail(
                    "prescriptionId", "PRESCRIPTION_DRAFT_PENDING", id.toString()
            )).toList();
            throw new BusinessException(ErrorCode.PRESCRIPTION_DRAFT_PENDING, new APIError(details));
        }
    }

    private RoomTicket transition(RoomState state, String target, UUID actor, String reason) {
        RoomTicket ticket = state.progress().ticket();
        outpatientTicketRepository.transition(ticket.id(), target, actor, reason);

        return requireTicket(ticket.roomId(), ticket.id()).progress().ticket();
    }

    private void audit(RoomState state, UUID actor, String reason) {
        outpatientAuditRepository.recordUpdate(
                actor, state.patientId(), "medical_encounters",
                state.progress().encounterId(), reason
        );
    }
}
