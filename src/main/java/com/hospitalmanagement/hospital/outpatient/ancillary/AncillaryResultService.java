package com.hospitalmanagement.hospital.outpatient.ancillary;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.encounter.service.EncounterAccess;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.Draft;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.EnterResult;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.ResultValues;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.Results;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.VerifiedResult;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryOrderStore.OrderState;

import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
class AncillaryResultService {
    private final AncillaryAccess ancillaryAccess;
    private final AncillaryOrderStore ancillaryOrderStore;
    private final AncillaryResultStore ancillaryResultStore;

    @Transactional
    public Draft enter(UUID service, UUID order, UUID actor, EnterResult request) {
        var state = ancillaryAccess.scopedOrder(order, service, actor, true, false);
        if (state.order().performedAt() == null) {
            throw new BusinessException(ErrorCode.ANCILLARY_ORDER_STATE);
        }

        int revision = currentRevision(order);
        boolean verifier = ancillaryAccess.requireGrant(service, actor, false, true);
        if (!actor.equals(state.performerId()) && (revision == 0 || !verifier)) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ACCESS_DENIED);
        }

        var draft = ancillaryResultStore.draft(order);
        if (revision != request.expectedRevision()
                || !Objects.equals(draft.map(Draft::id).orElse(null), request.expectedDraftId())
        ) {
            throw new BusinessException(ErrorCode.ANCILLARY_RESULT_CONFLICT);
        }

        if (draft.isPresent() && !actor.equals(draft.get().reportedBy())) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ACCESS_DENIED);
        }

        ResultValues values = validate(state, request, revision);
        Draft saved = ancillaryResultStore.saveDraft(order, revision, actor, values);
        ancillaryOrderStore.audit(state.patientId(), actor, order, "update", "ancillary_result_drafted");
        return saved;
    }

    @Transactional
    public VerifiedResult verify(UUID service, UUID order, UUID actor, UUID expectedDraft) {
        var state = ancillaryAccess.scopedOrder(order, service, actor, true, true);
        Draft draft = ancillaryResultStore.draft(order)
                .filter(candidate -> candidate.id().equals(expectedDraft))
                .filter(candidate -> candidate.expectedRevision() == currentRevision(order))
                .orElseThrow(() -> new BusinessException(ErrorCode.ANCILLARY_RESULT_CONFLICT));

        if (actor.equals(draft.reportedBy())) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ACCESS_DENIED);
        }

        checkAttachment(state, draft.values().attachmentId());
        boolean initial = draft.expectedRevision() == 0;
        UUID audit = ancillaryOrderStore.audit(
                state.patientId(), actor, order,
                initial ? "sign" : "correct", "ancillary_result_verified"
        );
        ancillaryResultStore.publish(order, actor, audit);

        if (initial) {
            ancillaryOrderStore.changeStatus(order, "completed", actor, null);
            ancillaryOrderStore.event(order, "completed", actor, null, audit);
        }

        return ancillaryResultStore.history(order, null, 1).get(0);
    }

    @Transactional
    public Results forStaff(UUID service, UUID order, UUID actor, Integer before, int size) {
        var state = ancillaryAccess.scopedOrder(order, service, actor, false, false);
        boolean verifier = ancillaryAccess.requireGrant(service, actor, false, true);
        Draft visibleDraft = ancillaryResultStore.draft(order)
                .filter(candidate -> verifier || actor.equals(candidate.reportedBy()))
                .orElse(null);

        return history(state, actor, before, size, visibleDraft);
    }

    @Transactional
    public Results forDoctor(
            UUID visit,
            UUID encounter,
            UUID order,
            Integer before,
            int size,
            JwtAuthenticationToken authentication
    ) {
        UUID actor = EncounterAccess.actorId(authentication);
        UUID doctor = ancillaryAccess.doctor(actor, authentication);
        var room = ancillaryAccess.assignedRoom(encounter, doctor, actor, false);
        if (!visit.equals(room.ticket().visitId())) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }

        var state = ancillaryAccess.requireOrder(order);
        if (!visit.equals(state.order().visitId())
                || !encounter.equals(state.order().encounterId())
        ) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }

        return history(state, actor, before, size, null);
    }

    private Results history(OrderState state, UUID actor, Integer before, int size, Draft draft) {
        UUID order = state.order().id();
        var current = ancillaryResultStore.history(order, null, 1).stream().findFirst().orElse(null);
        var history = ancillaryResultStore.history(order, before, size);
        ancillaryOrderStore.auditRead(state, actor, "ancillary_result_read");
        return new Results(order, draft, current, history);
    }

    private int currentRevision(UUID order) {
        return ancillaryResultStore.history(order, null, 1).stream()
                .findFirst()
                .map(VerifiedResult::revision)
                .orElse(0);
    }

    private ResultValues validate(OrderState state, EnterResult request, int revision) {
        boolean lab = "lab".equals(state.order().service().kind());
        if ((lab && (request.numericValue() == null || request.text() != null))
                || (!lab && (request.numericValue() != null || request.unit() != null))
                || (revision == 0 && request.correctionReason() != null)
        ) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        checkAttachment(state, request.attachmentId());

        return new ResultValues(
                request.numericValue(),
                lab ? null : AncillaryWorkService.requiredText(request.text()),
                lab ? AncillaryWorkService.requiredText(request.unit()) : null,
                request.attachmentId(),
                revision == 0 ? null : AncillaryWorkService.requiredText(request.correctionReason())
        );
    }

    private void checkAttachment(OrderState state, UUID attachment) {
        UUID encounter = state.order().encounterId();
        if (attachment != null
                && !ancillaryResultStore.attachmentInRoom(attachment, encounter, state.patientId())
        ) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }
    }
}
