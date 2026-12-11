package com.hospitalmanagement.hospital.outpatient.ancillary;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.encounter.service.EncounterAccess;
import com.hospitalmanagement.hospital.logging.ApiTrafficLogging;
import com.hospitalmanagement.hospital.outpatient.OutpatientRequestLocks;
import com.hospitalmanagement.hospital.outpatient.OutpatientWriteResult;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.CatalogService;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.OperatorContext;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.CreateOrder;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.ServiceGrant;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.WorkItem;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryOrderStore.OrderState;

import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
class AncillaryWorkService {
    private final AncillaryAccess ancillaryAccess;
    private final AncillaryOrderStore ancillaryOrderStore;
    private final AncillaryFinanceStore ancillaryFinanceStore;
    private final OutpatientRequestLocks outpatientRequestLocks;
    private final Clock clinicClock;

    @Transactional(readOnly = true)
    public List<ServiceGrant> activeGrants(
            UUID after,
            int size,
            JwtAuthenticationToken authentication
    ) {
        EncounterAccess.requireRole(authentication, "ROLE_STAFF");
        UUID actor = EncounterAccess.actorId(authentication);

        return ancillaryOrderStore.activeGrants(actor, after, size);
    }

    public List<CatalogService> catalog(
            UUID after,
            int size,
            JwtAuthenticationToken authentication
    ) {
        ancillaryAccess.doctor(EncounterAccess.actorId(authentication), authentication);
        return ancillaryOrderStore.catalog(
                after,
                size,
                LocalDate.now(clinicClock)
        );
    }

    @Transactional
    public OutpatientWriteResult<WorkItem> create(
            UUID encounter,
            String key,
            CreateOrder request,
            JwtAuthenticationToken authentication
    ) {
        UUID actor = EncounterAccess.actorId(authentication);
        UUID doctor = ancillaryAccess.doctor(actor, authentication);

        outpatientRequestLocks.lockRequest("ancillary-order", actor + ":" + key);

        var room = ancillaryAccess.assignedRoom(encounter, doctor, actor, true);

        UUID visit = room.ticket().visitId();
        String clinical = requiredText(request.clinicalRequest());

        var previous = ancillaryOrderStore.findRequest(actor, key);

        if (previous.isPresent()) {
            WorkItem original = previous.get().item();

            if (!original.order().encounterId().equals(encounter)
                    || !original.order().service().id().equals(request.serviceId())
                    || original.order().required() != request.required()
                    || !original.clinicalRequest().equals(clinical)
            ) {
                throw new BusinessException(ErrorCode.OUTPATIENT_REQUEST_CONFLICT);
            }

            ApiTrafficLogging.businessDecision("AncillaryWorkService.create", "replayed");
            return new OutpatientWriteResult<>(original, true);
        }

        if (!"in_progress".equals(room.status())
                || !"serving".equals(room.ticket().status())
        ) {
            throw new BusinessException(ErrorCode.CLINICAL_ENCOUNTER_NOT_IN_PROGRESS);
        }

        LocalDate pricedOn = LocalDate.now(clinicClock);

        var service = ancillaryOrderStore.findService(request.serviceId(), pricedOn)
                .orElseThrow(() -> new BusinessException(ErrorCode.ANCILLARY_SERVICE_UNAVAILABLE));
        var paid = ancillaryFinanceStore.paidVisit(visit).orElseThrow();

        Long estimate = service.estimatedBhytPatientPayVnd();

        if ("service".equals(paid.category())) {
            estimate = service.priceVnd();
        }

        var command = new CreateOrder(request.serviceId(), clinical, request.required());

        UUID id = ancillaryOrderStore.create(
                visit,
                encounter,
                doctor,
                actor,
                key,
                command,
                service,
                estimate,
                pricedOn
        );

        OrderState created = ancillaryAccess.requireOrder(id);
        event(created, actor, "create", "ancillary_order_created", null);

        return new OutpatientWriteResult<>(created.item(), false);
    }

    @Transactional
    public List<WorkItem> roomOrders(
            UUID encounter,
            UUID after,
            int size,
            JwtAuthenticationToken authentication
    ) {
        UUID actor = EncounterAccess.actorId(authentication);
        UUID doctor = ancillaryAccess.doctor(actor, authentication);

        ancillaryAccess.assignedRoom(encounter, doctor, actor, false);

        var rows = ancillaryOrderStore.forRoom(encounter, after, size);

        rows.forEach(row -> ancillaryOrderStore.auditRead(
                row,
                actor,
                "ancillary_room_orders"
        ));

        return rows.stream().map(OrderState::item).toList();
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public List<WorkItem> worklist(UUID service, UUID actor, UUID after, int size) {
        ancillaryAccess.requireGrant(service, actor, false, true);

        var rows = ancillaryOrderStore.worklist(service, after, size);

        rows.forEach(row -> ancillaryOrderStore.auditRead(
                row,
                actor,
                "ancillary_service_worklist"
        ));

        return rows.stream().map(row -> new WorkItem(
                row.order(),
                row.item().clinicalRequest(),
                new OperatorContext(actor.equals(row.performerId()), row.roomDeparted())
        )).toList();
    }

    @Transactional
    public WorkItem cancel(
            UUID encounter,
            UUID order,
            String reason,
            JwtAuthenticationToken authentication
    ) {
        UUID actor = EncounterAccess.actorId(authentication);
        UUID doctor = ancillaryAccess.doctor(actor, authentication);

        ancillaryAccess.assignedRoom(encounter, doctor, actor, true);

        var state = ancillaryAccess.requireOrder(order);

        if (!state.order().encounterId().equals(encounter)) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }

        if (!List.of("ordered", "in_progress").contains(state.order().status())
                || state.order().workStartedAt() != null
        ) {
            throw new BusinessException(ErrorCode.ANCILLARY_ORDER_STATE);
        }

        String cleanReason = requiredText(reason);
        ancillaryOrderStore.changeStatus(order, "cancelled", actor, cleanReason);
        var cancelled = ancillaryAccess.requireOrder(order);

        event(cancelled, actor, "cancel", "ancillary_order_cancelled", cleanReason);

        return cancelled.item();
    }

    @Transactional
    public WorkItem start(UUID service, UUID order, UUID actor) {
        var state = ancillaryAccess.scopedOrder(order, service, actor, true, false);
        requireApproved(state);

        if (!"ordered".equals(state.order().status()) || state.roomDeparted()) {
            throw new BusinessException(ErrorCode.ANCILLARY_ORDER_STATE);
        }

        ancillaryOrderStore.changeStatus(order, "in_progress", actor, null);

        var started = ancillaryAccess.requireOrder(order);

        event(started, actor, "update", "ancillary_work_started", null);

        return started.item();
    }

    @Transactional
    public WorkItem begin(UUID service, UUID order, UUID actor) {
        var state = ancillaryAccess.scopedOrder(order, service, actor, true, false);
        requirePerformer(state, actor);

        if (state.order().workStartedAt() != null) {
            return state.item();
        }

        if (!"in_progress".equals(state.order().status()) || state.roomDeparted()) {
            throw new BusinessException(ErrorCode.ANCILLARY_ORDER_STATE);
        }

        ancillaryOrderStore.recordWorkStart(order, state.order().visitId(), actor);
        var started = ancillaryAccess.requireOrder(order);
        event(started, actor, "update", "ancillary_work_begun", null);

        return started.item();
    }

    @Transactional
    public WorkItem perform(UUID service, UUID order, UUID actor) {
        var state = ancillaryAccess.scopedOrder(order, service, actor, true, false);
        requirePerformer(state, actor);

        if (state.order().performedAt() != null) {
            return state.item();
        }

        if (!"in_progress".equals(state.order().status())
                || (state.roomDeparted() && state.order().workStartedAt() == null)
        ) {
            throw new BusinessException(ErrorCode.ANCILLARY_ORDER_STATE);
        }

        ancillaryFinanceStore.perform(state, actor);

        var performed = ancillaryAccess.requireOrder(order);

        event(performed, actor, "update", "ancillary_work_performed", "performance_recorded");

        return performed.item();
    }

    private void requirePerformer(OrderState state, UUID actor) {
        requireApproved(state);

        if (!actor.equals(state.performerId())) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ACCESS_DENIED);
        }
    }

    private void requireApproved(OrderState state) {
        if (state.order().authorizationId() == null
                || state.order().confirmedPatientPayVnd() == null
        ) {
            throw new BusinessException(ErrorCode.ANCILLARY_DEPOSIT_REQUIRED);
        }
    }

    private void event(OrderState state, UUID actor, String operation, String code, String reason) {
        UUID order = state.order().id();
        UUID audit = ancillaryOrderStore.audit(state.patientId(), actor, order, operation, code);

        ancillaryOrderStore.event(order, state.order().status(), actor, reason, audit);
    }

    public static String requiredText(String value) {
        if (value == null || value.isBlank() || value.indexOf(0) >= 0) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        return value.strip();
    }
}
