package com.hospitalmanagement.hospital.outpatient.intake;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.logging.ApiTrafficLogging;
import com.hospitalmanagement.hospital.outpatient.OutpatientRequestLocks;
import com.hospitalmanagement.hospital.outpatient.OutpatientTicketRepository;
import com.hospitalmanagement.hospital.outpatient.OutpatientWriteResult;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.ReceptionQueue;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.Ticket;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.TicketCommand;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.TicketPage;
import com.hospitalmanagement.hospital.outpatient.intake.ReceptionQueueStore.TicketState;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ReceptionService {
    private static final String CATEGORY_CORRECTION = "payment_category_mismatch";

    private final ReceptionQueueStore receptionQueueStore;
    private final Clock clinicClock;
    private final OutpatientRequestLocks outpatientRequestLocks;
    private final OutpatientTicketRepository outpatientTicketRepository;

    @Transactional
    public OutpatientWriteResult<Ticket> issue(TicketCommand request, UUID actor) {
        UUID id = request.requestId();
        outpatientRequestLocks.lockRequest("reception-ticket", id.toString());

        var original = receptionQueueStore.find(id, false);

        if (original.isPresent()) {
            Ticket ticket = original.get().ticket();

            if (ticket.queue() != request.queue() || !receptionQueueStore.wasIssuedBy(id, actor)) {
                throw new BusinessException(ErrorCode.OUTPATIENT_REQUEST_CONFLICT);
            }

            ApiTrafficLogging.businessDecision("ReceptionService.issue", "replayed");
            return new OutpatientWriteResult<>(ticket, true);
        }

        receptionQueueStore.issue(id, request.queue(), LocalDate.now(clinicClock), actor);

        return new OutpatientWriteResult<>(get(id), false);
    }

    @Transactional
    public Optional<Ticket> callNext(TicketCommand request, UUID actor) {
        UUID id = request.requestId();

        outpatientRequestLocks.lockRequest("reception-desk", actor.toString());
        outpatientRequestLocks.lockRequest("reception-call", id.toString());

        var previous = receptionQueueStore.findCall(id);

        if (previous.isPresent()) {
            var call = previous.get();

            Ticket ticket = get(call.ticketId());

            if (!call.actor().equals(actor) || ticket.queue() != request.queue()) {
                throw new BusinessException(ErrorCode.OUTPATIENT_REQUEST_CONFLICT);
            }

            ApiTrafficLogging.businessDecision("ReceptionService.callNext", "replayed");
            return Optional.of(ticket);
        }

        var next = receptionQueueStore.lockNext(request.queue(), LocalDate.now(clinicClock));

        if (next.isEmpty()) {
            ApiTrafficLogging.businessDecision("ReceptionService.callNext", "queue_empty");
            return Optional.empty();
        }

        receptionQueueStore.recordCall(id, next.get(), actor);

        return Optional.of(get(next.get()));
    }

    @Transactional
    public Ticket changeMissedState(
            UUID id,
            Instant expectedChangedAt,
            boolean recover,
            UUID actor
    ) {
        outpatientRequestLocks.lockRequest("reception-desk", actor.toString());
        TicketState state = required(id, true);

        if (!state.changedBy().equals(actor)) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ACCESS_DENIED);
        }

        String expectedStatus = recover ? "missed" : "serving";

        if (state.visitId() != null
                || !expectedStatus.equals(state.ticket().status())
                || !state.ticket().changedAt().equals(expectedChangedAt)
        ) {
            throw new BusinessException(ErrorCode.OUTPATIENT_TICKET_STATE);
        }

        if (recover) {
            if (receptionQueueStore.isServing(actor)) {
                throw new BusinessException(ErrorCode.OUTPATIENT_RECEPTION_BUSY);
            }

            outpatientTicketRepository.transition(id, "serving", actor, "reception_missed_recovered");
        } else {
            outpatientTicketRepository.transition(id, "missed", actor, "reception_patient_absent");
        }

        return get(id);
    }

    @Transactional
    public Ticket cancelForCategoryCorrection(UUID id, UUID actor) {
        TicketState state = required(id, true);

        if (!state.changedBy().equals(actor)) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ACCESS_DENIED);
        }

        if ("cancelled".equals(state.ticket().status())
                && CATEGORY_CORRECTION.equals(state.reason())
        ) {
            return state.ticket();
        }

        if (state.visitId() != null || !"serving".equals(state.ticket().status())
                || state.ticket().queue() == ReceptionQueue.PRIORITY
        ) {
            throw new BusinessException(ErrorCode.OUTPATIENT_TICKET_STATE);
        }

        outpatientTicketRepository.transition(id, "cancelled", actor, CATEGORY_CORRECTION);

        return get(id);
    }

    public Ticket get(UUID id) {
        return required(id, false).ticket();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void requireServingClaim(UUID id, UUID actor) {
        TicketState state = required(id, true);

        if (!state.changedBy().equals(actor)) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ACCESS_DENIED);
        }

        if (state.visitId() != null || !"serving".equals(state.ticket().status())) {
            throw new BusinessException(ErrorCode.OUTPATIENT_TICKET_STATE);
        }
    }

    public TicketPage list(ReceptionQueue category, LocalDate date, long after, int size) {
        LocalDate scope = Objects.requireNonNullElseGet(date, () -> LocalDate.now(clinicClock));
        List<Ticket> tickets = receptionQueueStore.list(category, scope, after, size + 1);

        if (tickets.size() <= size) {
            return new TicketPage(tickets, null);
        }

        return new TicketPage(
                List.copyOf(tickets.subList(0, size)),
                tickets.get(size - 1).number()
        );
    }

    private TicketState required(UUID id, boolean lock) {
        return receptionQueueStore.find(id, lock)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
    }
}
