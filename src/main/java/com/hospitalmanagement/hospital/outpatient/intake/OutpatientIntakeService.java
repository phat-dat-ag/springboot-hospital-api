package com.hospitalmanagement.hospital.outpatient.intake;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.encounter.repository.OpenEncounterLookup;
import com.hospitalmanagement.hospital.logging.ApiTrafficLogging;
import com.hospitalmanagement.hospital.outpatient.CashierAssignmentRepository;
import com.hospitalmanagement.hospital.outpatient.OutpatientAuditRepository;
import com.hospitalmanagement.hospital.outpatient.OutpatientRequestLocks;
import com.hospitalmanagement.hospital.outpatient.OutpatientTicketRepository;
import com.hospitalmanagement.hospital.outpatient.OutpatientVisitRepository;
import com.hospitalmanagement.hospital.outpatient.OutpatientVisitRepository.VisitState;
import com.hospitalmanagement.hospital.outpatient.OutpatientWriteResult;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.ConfirmPayment;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.PaymentMethod;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.Quote;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.RegisterVisit;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.Room;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.RoomPage;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.Visit;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.VisitRoom;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeStore.PostedPayment;
import com.hospitalmanagement.hospital.patient.repository.PatientRepository;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class OutpatientIntakeService {
    private final IntakeStore intakeStore;
    private final ReceptionQueueStore receptionQueueStore;
    private final ExaminationPricing examinationPricing;
    private final PatientRepository patientRepository;
    private final OpenEncounterLookup openEncounterLookup;
    private final Clock clinicClock;
    private final OutpatientRequestLocks outpatientRequestLocks;
    private final OutpatientAuditRepository outpatientAuditRepository;
    private final CashierAssignmentRepository cashierAssignmentRepository;
    private final OutpatientVisitRepository outpatientVisitRepository;
    private final OutpatientTicketRepository outpatientTicketRepository;

    @Transactional
    public OutpatientWriteResult<Visit> register(
            UUID ticketId,
            RegisterVisit request,
            UUID actor
    ) {
        List<UUID> roomIds = request.roomIds().stream().distinct().sorted().toList();

        if (roomIds.size() != request.roomIds().size()) {
            throw new BusinessException(ErrorCode.OUTPATIENT_DUPLICATE_ROOM);
        }

        var ticket = receptionQueueStore.find(ticketId, true)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));

        if (ticket.visitId() != null) {
            var visit = requireVisit(ticket.visitId(), false);

            return replayRegistration(visit, request, roomIds, actor);
        }

        if (!ticket.changedBy().equals(actor)) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ACCESS_DENIED);
        }

        if (!"serving".equals(ticket.ticket().status())) {
            throw new BusinessException(ErrorCode.OUTPATIENT_TICKET_STATE);
        }

        if (!ticket.ticket().queue().accepts(request.paymentCategory())) {
            throw new BusinessException(ErrorCode.OUTPATIENT_QUEUE_CATEGORY);
        }

        requireActivePatient(request.patientId());
        OffsetDateTime scheduledAt = OffsetDateTime.now(clinicClock);
        LocalDate day = scheduledAt.toLocalDate();

        if (openEncounterLookup.exists(request.patientId(), day)) {
            throw new BusinessException(ErrorCode.ENCOUNTER_OPEN_VISIT);
        }

        requireAvailableRooms(roomIds);
        VisitState visit = new VisitState(
                UUID.randomUUID(),
                request.patientId(),
                request.paymentCategory(),
                day,
                actor,
                ticketId
        );

        Quote quote = examinationPricing.quote(visit, roomIds, day, true);

        intakeStore.insertVisit(visit);

        for (UUID roomId : roomIds) {
            intakeStore.insertRoom(visit, roomId, quote, scheduledAt);
        }

        receptionQueueStore.linkVisit(ticketId, visit.id(), actor);
        outpatientAuditRepository.recordCreation(actor, visit.patientId(), "outpatient_visits", visit.id(), "intake_registered");

        return new OutpatientWriteResult<>(view(visit, intakeStore.findRooms(visit.id()), quote, null), false);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Visit get(UUID id, UUID actor) {
        VisitState visit = requireVisit(id, false);

        if (!visit.registrar().equals(actor) && !cashierAssignmentRepository.isCashier(actor, false)) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ACCESS_DENIED);
        }

        return review(visit, intakeStore.findRooms(id));
    }

    public RoomPage rooms(UUID after, int size) {
        List<Room> rooms = intakeStore.listRooms(after, size + 1);

        if (rooms.size() <= size) {
            return new RoomPage(rooms, null);
        }

        return new RoomPage(
                List.copyOf(rooms.subList(0, size)),
                rooms.get(size - 1).id()
        );
    }

    @Transactional
    public OutpatientWriteResult<Visit> confirm(
            UUID visitId,
            ConfirmPayment request,
            UUID actor,
            String key
    ) {
        if (!cashierAssignmentRepository.isCashier(actor, true)) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ACCESS_DENIED);
        }

        outpatientRequestLocks.lockRequest("examination-payment", actor + "|" + key);
        VisitState visit = requireVisit(visitId, true);
        requireActivePatient(visit.patientId());

        var previous = intakeStore.findPayment(visitId);
        var keyedMovement = intakeStore.findRequestMovement(actor, key);

        if (keyedMovement.isPresent()) {
            UUID movementId = keyedMovement.get();
            var original = previous.filter(paid -> paid.payment().id().equals(movementId))
                    .filter(paid -> request.quoteToken().equals(paid.quoteToken()))
                    .filter(paid -> request.method() == paid.payment().method())
                    .orElseThrow(() ->
                            new BusinessException(ErrorCode.OUTPATIENT_REQUEST_CONFLICT)
                    );

            ApiTrafficLogging.businessDecision("OutpatientIntakeService.confirm", "replayed");
            return new OutpatientWriteResult<>(
                    view(visit, intakeStore.findRooms(visitId), null, original),
                    true
            );
        }

        if (previous.isPresent()) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ALREADY_PAID);
        }

        List<VisitRoom> rooms = intakeStore.findRooms(visitId);
        List<UUID> roomIds = roomIds(rooms);
        requireAvailableRooms(roomIds);

        LocalDate day = LocalDate.now(clinicClock);
        Quote quote = examinationPricing.quote(visit, roomIds, day, true);

        if (!quote.token().equals(request.quoteToken())) {
            throw new BusinessException(ErrorCode.OUTPATIENT_QUOTE_STALE);
        }

        if ((quote.amountVnd() == 0) != (request.method() == PaymentMethod.NO_AMOUNT_DUE)) {
            throw new BusinessException(ErrorCode.OUTPATIENT_PAYMENT_METHOD);
        }

        UUID paymentId = UUID.randomUUID();

        intakeStore.applyQuote(visitId, quote, day);
        intakeStore.postPayment(paymentId, visitId, actor, key, quote, request.method());

        for (VisitRoom room : rooms) {
            intakeStore.issueRoomTicket(visitId, room, day, actor);
        }

        outpatientTicketRepository.transition(visit.ticketId(), "served", actor, "examination_payment_posted");
        outpatientAuditRepository.recordCreation(
                actor,
                visit.patientId(),
                "outpatient_money_movements",
                paymentId,
                "examination_payment_posted"
        );

        PostedPayment posted = intakeStore.findPayment(visitId).orElseThrow();

        return new OutpatientWriteResult<>(view(visit, intakeStore.findRooms(visitId), null, posted), false);
    }

    private OutpatientWriteResult<Visit> replayRegistration(
            VisitState visit,
            RegisterVisit request,
            List<UUID> roomIds,
            UUID actor
    ) {
        if (!visit.registrar().equals(actor)) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ACCESS_DENIED);
        }

        List<VisitRoom> rooms = intakeStore.findRooms(visit.id());
        if (!visit.patientId().equals(request.patientId())
                || visit.category() != request.paymentCategory()
                || !roomIds(rooms).equals(roomIds)
        ) {
            throw new BusinessException(ErrorCode.OUTPATIENT_REQUEST_CONFLICT);
        }

        ApiTrafficLogging.businessDecision("OutpatientIntakeService.register", "replayed");
        return new OutpatientWriteResult<>(review(visit, rooms), true);
    }

    private Visit review(VisitState visit, List<VisitRoom> rooms) {
        var payment = intakeStore.findPayment(visit.id());

        if (payment.isPresent()) {
            return view(visit, rooms, null, payment.get());
        }

        Quote quote = examinationPricing.quote(
                visit,
                roomIds(rooms),
                LocalDate.now(clinicClock),
                false
        );

        return view(visit, rooms, quote, null);
    }

    private Visit view(
            VisitState visit,
            List<VisitRoom> rooms,
            Quote quote,
            PostedPayment paid
    ) {
        List<VisitRoom> displayRooms = rooms;

        if (quote != null) {
            displayRooms = rooms.stream()
                    .map(room -> new VisitRoom(
                            room.encounterId(),
                            room.room(),
                            quote.unitPriceVnd(),
                            null,
                            null,
                            null,
                            null
                    ))
                    .toList();
        }

        return new Visit(
                visit.id(),
                visit.ticketId(),
                visit.date(),
                visit.category(),
                paid == null ? "awaiting_payment" : "paid",
                quote,
                paid == null ? null : paid.payment(),
                displayRooms
        );
    }

    private VisitState requireVisit(UUID id, boolean lock) {
        return outpatientVisitRepository.findVisit(id, lock)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
    }

    private void requireActivePatient(UUID id) {
        patientRepository.findByIdForUpdate(id)
                .filter(patient -> patient.getDeletedAt() == null)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
    }

    private void requireAvailableRooms(List<UUID> roomIds) {
        if (roomIds.isEmpty() || !intakeStore.areRoomsAvailable(roomIds)) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ROOM_UNAVAILABLE);
        }
    }

    private List<UUID> roomIds(List<VisitRoom> rooms) {
        return rooms.stream().map(room -> room.room().id()).sorted().toList();
    }
}
