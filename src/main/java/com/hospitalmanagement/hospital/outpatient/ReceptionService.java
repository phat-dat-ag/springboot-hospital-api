package com.hospitalmanagement.hospital.outpatient;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.outpatient.IntakeDtos.ReceptionQueue;
import com.hospitalmanagement.hospital.outpatient.IntakeDtos.Ticket;
import com.hospitalmanagement.hospital.outpatient.IntakeDtos.TicketCommand;
import com.hospitalmanagement.hospital.outpatient.IntakeDtos.TicketPage;
import com.hospitalmanagement.hospital.outpatient.IntakeDtos.WriteResult;
import com.hospitalmanagement.hospital.outpatient.ReceptionQueueStore.TicketState;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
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

    private final ReceptionQueueStore queue;
    private final IntakeStore store;
    private final Clock clinicClock;

    @Transactional
    public WriteResult<Ticket> issue(TicketCommand request, UUID actor) {
        UUID id = request.requestId();
        store.lockRequest("reception-ticket", id.toString());

        var original = queue.find(id, false);

        if (original.isPresent()) {
            Ticket ticket = original.get().ticket();

            if (ticket.queue() != request.queue() || !queue.wasIssuedBy(id, actor)) {
                throw new BusinessException(ErrorCode.OUTPATIENT_REQUEST_CONFLICT);
            }

            return new WriteResult<>(ticket, true);
        }

        queue.issue(id, request.queue(), LocalDate.now(clinicClock), actor);

        return new WriteResult<>(get(id), false);
    }

    @Transactional
    public Optional<Ticket> callNext(TicketCommand request, UUID actor) {
        UUID id = request.requestId();

        store.lockRequest("reception-desk", actor.toString());
        store.lockRequest("reception-call", id.toString());

        var previous = queue.findCall(id);

        if (previous.isPresent()) {
            var call = previous.get();

            Ticket ticket = get(call.ticketId());

            if (!call.actor().equals(actor) || ticket.queue() != request.queue()) {
                throw new BusinessException(ErrorCode.OUTPATIENT_REQUEST_CONFLICT);
            }

            return Optional.of(ticket);
        }

        var next = queue.lockNext(request.queue(), LocalDate.now(clinicClock));

        if (next.isEmpty()) {
            return Optional.empty();
        }

        queue.recordCall(id, next.get(), actor);

        return Optional.of(get(next.get()));
    }

    @Transactional
    public Ticket changeMissedState(
            UUID id,
            Instant expectedChangedAt,
            boolean recover,
            UUID actor
    ) {
        store.lockRequest("reception-desk", actor.toString());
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
            if (queue.isServing(actor)) {
                throw new BusinessException(ErrorCode.OUTPATIENT_RECEPTION_BUSY);
            }

            queue.transition(id, "serving", actor, "reception_missed_recovered");
        } else {
            queue.transition(id, "missed", actor, "reception_patient_absent");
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

        queue.transition(id, "cancelled", actor, CATEGORY_CORRECTION);

        return get(id);
    }

    public Ticket get(UUID id) {
        return required(id, false).ticket();
    }

    public TicketPage list(ReceptionQueue category, LocalDate date, long after, int size) {
        LocalDate scope = Objects.requireNonNullElseGet(date, () -> LocalDate.now(clinicClock));
        List<Ticket> tickets = queue.list(category, scope, after, size + 1);

        if (tickets.size() <= size) {
            return new TicketPage(tickets, null);
        }

        return new TicketPage(
                List.copyOf(tickets.subList(0, size)),
                tickets.get(size - 1).number()
        );
    }

    private TicketState required(UUID id, boolean lock) {
        return queue.find(id, lock)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
    }
}
