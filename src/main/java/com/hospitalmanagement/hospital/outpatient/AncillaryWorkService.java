package com.hospitalmanagement.hospital.outpatient;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.encounter.service.EncounterAccess;
import com.hospitalmanagement.hospital.outpatient.AncillaryDtos.CatalogService;
import com.hospitalmanagement.hospital.outpatient.AncillaryDtos.CreateOrder;
import com.hospitalmanagement.hospital.outpatient.AncillaryDtos.WorkItem;
import com.hospitalmanagement.hospital.outpatient.AncillaryOrderStore.OrderState;
import com.hospitalmanagement.hospital.outpatient.IntakeDtos.WriteResult;

import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
class AncillaryWorkService {
    private final AncillaryAccess access;
    private final AncillaryOrderStore orders;
    private final AncillaryFinanceStore finance;
    private final IntakeStore intake;

    public List<CatalogService> catalog(
            UUID after,
            int size,
            JwtAuthenticationToken authentication
    ) {
        access.doctor(EncounterAccess.actorId(authentication), authentication);
        return orders.catalog(after, size);
    }

    @Transactional
    public WriteResult<WorkItem> create(
            UUID encounter,
            String key,
            CreateOrder request,
            JwtAuthenticationToken authentication
    ) {
        UUID actor = EncounterAccess.actorId(authentication);
        UUID doctor = access.doctor(actor, authentication);
        intake.lockRequest("ancillary-order", actor + ":" + key);
        var room = access.assignedRoom(encounter, doctor, actor, true);
        UUID visit = room.progress().ticket().visitId();
        String clinical = requiredText(request.clinicalRequest());

        var previous = orders.findRequest(actor, key);
        if (previous.isPresent()) {
            WorkItem original = previous.get().item();

            if (!original.order().encounterId().equals(encounter)
                    || !original.order().service().id().equals(request.serviceId())
                    || original.order().required() != request.required()
                    || !original.clinicalRequest().equals(clinical)
            ) {
                throw new BusinessException(ErrorCode.OUTPATIENT_REQUEST_CONFLICT);
            }

            return new WriteResult<>(original, true);
        }

        if (!"in_progress".equals(room.progress().status())
                || !"serving".equals(room.progress().ticket().status())
        ) {
            throw new BusinessException(ErrorCode.CLINICAL_ENCOUNTER_NOT_IN_PROGRESS);
        }

        var service = orders.findService(request.serviceId())
                .orElseThrow(() -> new BusinessException(ErrorCode.ANCILLARY_SERVICE_UNAVAILABLE));
        var paid = finance.paidVisit(visit).orElseThrow();
        Long estimate = service.estimatedBhytPatientPayVnd();
        if ("service".equals(paid.category())) {
            estimate = service.priceVnd();
        }

        var command = new CreateOrder(request.serviceId(), clinical, request.required());
        UUID id = orders.create(visit, encounter, doctor, actor, key, command, service, estimate);
        OrderState created = access.requireOrder(id);
        event(created, actor, "create", "ancillary_order_created", null);
        return new WriteResult<>(created.item(), false);
    }

    @Transactional
    public List<WorkItem> roomOrders(
            UUID encounter,
            UUID after,
            int size,
            JwtAuthenticationToken authentication
    ) {
        UUID actor = EncounterAccess.actorId(authentication);
        UUID doctor = access.doctor(actor, authentication);
        access.assignedRoom(encounter, doctor, actor, false);

        var rows = orders.forRoom(encounter, after, size);
        rows.forEach(row -> orders.auditRead(row, actor, "ancillary_room_orders"));
        return rows.stream().map(OrderState::item).toList();
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public List<WorkItem> worklist(UUID service, UUID actor, UUID after, int size) {
        access.requireGrant(service, actor, false, true);
        var rows = orders.worklist(service, after, size);
        rows.forEach(row -> orders.auditRead(row, actor, "ancillary_service_worklist"));
        return rows.stream().map(OrderState::item).toList();
    }

    @Transactional
    public WorkItem cancel(
            UUID encounter,
            UUID order,
            String reason,
            JwtAuthenticationToken authentication
    ) {
        UUID actor = EncounterAccess.actorId(authentication);
        UUID doctor = access.doctor(actor, authentication);
        access.assignedRoom(encounter, doctor, actor, true);
        var state = access.requireOrder(order);
        if (!state.order().encounterId().equals(encounter)) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }

        if (!List.of("ordered", "in_progress").contains(state.order().status())
                || state.order().performedAt() != null
        ) {
            throw new BusinessException(ErrorCode.ANCILLARY_ORDER_STATE);
        }

        String cleanReason = requiredText(reason);
        orders.changeStatus(order, "cancelled", actor, cleanReason);
        var cancelled = access.requireOrder(order);
        event(cancelled, actor, "cancel", "ancillary_order_cancelled", cleanReason);
        return cancelled.item();
    }

    @Transactional
    public WorkItem start(UUID service, UUID order, UUID actor) {
        var state = access.scopedOrder(order, service, actor, true, false);
        requireApproved(state);
        if (!"ordered".equals(state.order().status())) {
            throw new BusinessException(ErrorCode.ANCILLARY_ORDER_STATE);
        }

        orders.changeStatus(order, "in_progress", actor, null);
        var started = access.requireOrder(order);
        event(started, actor, "update", "ancillary_work_started", null);
        return started.item();
    }

    @Transactional
    public WorkItem perform(UUID service, UUID order, UUID actor) {
        var state = access.scopedOrder(order, service, actor, true, false);
        requireApproved(state);
        if (!actor.equals(state.performerId())) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ACCESS_DENIED);
        }

        if (state.order().performedAt() != null) {
            return state.item();
        }

        if (!"in_progress".equals(state.order().status())) {
            throw new BusinessException(ErrorCode.ANCILLARY_ORDER_STATE);
        }

        finance.perform(state, actor);
        var performed = access.requireOrder(order);
        event(performed, actor, "update", "ancillary_work_performed", "performance_recorded");
        return performed.item();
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
        UUID audit = orders.audit(state.patientId(), actor, order, operation, code);
        orders.event(order, state.order().status(), actor, reason, audit);
    }

    static String requiredText(String value) {
        if (value == null || value.isBlank() || value.indexOf(0) >= 0) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        return value.strip();
    }
}
