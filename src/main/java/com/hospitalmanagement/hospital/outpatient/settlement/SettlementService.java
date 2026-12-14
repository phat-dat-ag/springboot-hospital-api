package com.hospitalmanagement.hospital.outpatient.settlement;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.encounter.service.EncounterAccess;
import com.hospitalmanagement.hospital.outpatient.CashierAssignmentRepository;
import com.hospitalmanagement.hospital.outpatient.OutpatientAuditRepository;
import com.hospitalmanagement.hospital.outpatient.OutpatientEvidenceDigest;
import com.hospitalmanagement.hospital.outpatient.OutpatientRequestLocks;
import com.hospitalmanagement.hospital.outpatient.OutpatientVisitRepository;
import com.hospitalmanagement.hospital.outpatient.OutpatientVisitRepository.CashierVisit;
import com.hospitalmanagement.hospital.outpatient.OutpatientVisitRepository.VisitState;
import com.hospitalmanagement.hospital.outpatient.OutpatientWriteResult;
import com.hospitalmanagement.hospital.outpatient.VisitLookupRequest;
import com.hospitalmanagement.hospital.outpatient.finalization.FinalizationDtos.Blocker;
import com.hospitalmanagement.hospital.outpatient.finalization.FinalizationService;
import com.hospitalmanagement.hospital.outpatient.settlement.SettlementDtos.CashierAction;
import com.hospitalmanagement.hospital.outpatient.settlement.SettlementDtos.CashierVisitPage;
import com.hospitalmanagement.hospital.outpatient.settlement.SettlementDtos.CashierVisitSummary;
import com.hospitalmanagement.hospital.outpatient.settlement.SettlementDtos.ConfirmSettlement;
import com.hospitalmanagement.hospital.outpatient.settlement.SettlementDtos.Outcome;
import com.hospitalmanagement.hospital.outpatient.settlement.SettlementDtos.SettlementReview;
import com.hospitalmanagement.hospital.outpatient.settlement.SettlementStore.State;

import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class SettlementService {
    private static final String ADMINISTRATIVE = "administrative";
    private static final String CLINICAL = "clinical";
    private static final String READY = "ready_for_settlement";
    private static final BigDecimal MAX_VND = BigDecimal.valueOf(Long.MAX_VALUE);

    private final SettlementStore settlementStore;
    private final CashierAssignmentRepository cashierAssignmentRepository;
    private final OutpatientAuditRepository outpatientAuditRepository;
    private final OutpatientVisitRepository outpatientVisitRepository;
    private final OutpatientRequestLocks outpatientRequestLocks;
    private final FinalizationService finalizationService;
    private final ObjectMapper objectMapper;

    @Transactional
    public CashierVisitPage lookupVisits(
            VisitLookupRequest request,

            boolean settled,

            JwtAuthenticationToken authentication
    ) {
        UUID actor = cashier(authentication);

        var rows = outpatientVisitRepository.findForCashier(request, settled);
        int size = request.size();

        var visits = rows.stream().limit(size).map(row -> {
            outpatientAuditRepository.recordRead(
                    actor,
                    row.patientId(),
                    "outpatient_visits",
                    row.visitId(),
                    "cashier_visit_lookup"
            );

            return new CashierVisitSummary(
                    row.visitId(),
                    row.registrationDate(),
                    row.number(),
                    actions(row),
                    row.settledAt() == null ? null : row.settledAt().toInstant()
            );
        }).toList();

        return new CashierVisitPage(
                visits,
                rows.size() > size ? rows.get(size - 1).visitId() : null
        );
    }

    private static List<CashierAction> actions(CashierVisit visit) {
        if (visit.settledAt() != null) {
            return List.of(CashierAction.READ_RECORDED_SETTLEMENT);
        }

        if (!visit.paid()) {
            return List.of(CashierAction.REVIEW_EXAMINATION_PAYMENT);
        }

        if (visit.signed()) {
            return List.of(CashierAction.REVIEW_SETTLEMENT);
        }

        return List.of(
                CashierAction.REVIEW_ANCILLARY_FINANCE,
                CashierAction.REVIEW_SETTLEMENT
        );
    }

    @Transactional
    public SettlementReview review(UUID visit, JwtAuthenticationToken authentication) {
        UUID actor = cashier(authentication);

        lockVisit(visit, false);
        State state = settlementStore.state(visit);

        var posted = settlementStore.posted(visit);

        if (posted.isPresent()) {
            Outcome outcome = posted.get().outcome();

            return new SettlementReview(
                    visit, "settled", outcome.closureType(), null, null, null,
                    List.of(), outcome.breakdown(), outcome
            );
        }

        return preview(visit, state, authentication);
    }

    @Transactional
    public OutpatientWriteResult<Outcome> confirm(
            UUID visit,
            ConfirmSettlement request,
            JwtAuthenticationToken authentication
    ) {
        UUID actor = cashier(authentication);

        String reason = normalizedReason(request.administrativeReason());
        outpatientRequestLocks.lockRequest("outpatient-settlement", actor + ":" + request.requestId());
        VisitState scope = lockVisit(visit, true);

        var posted = settlementStore.posted(visit);

        if (posted.isPresent()) {
            var original = posted.get();

            Outcome outcome = original.outcome();

            if (request.requestId().equals(original.requestId())
                    && request.reviewToken().equals(original.token())
                    && actor.equals(outcome.cashierId())
                    && Objects.equals(reason, outcome.administrativeReason())
                    && (!outcome.breakdown().requiresMovementConfirmation()
                    || Boolean.TRUE.equals(request.movementConfirmed()))
            ) {
                return new OutpatientWriteResult<>(outcome, true);
            }

            throw new BusinessException(ErrorCode.OUTPATIENT_SETTLEMENT_CONFLICT);
        }

        if (settlementStore.requestUsed(actor, request.requestId())) {
            throw new BusinessException(ErrorCode.OUTPATIENT_REQUEST_CONFLICT);
        }

        State state = settlementStore.state(visit);
        SettlementReview review = preview(visit, state, authentication);

        if (!READY.equals(review.status())) {
            throw new BusinessException(ErrorCode.OUTPATIENT_SETTLEMENT_BLOCKED);
        }

        if (!request.reviewToken().equals(review.reviewToken())) {
            throw new BusinessException(ErrorCode.OUTPATIENT_SETTLEMENT_STALE);
        }

        if (ADMINISTRATIVE.equals(review.closureType()) != (reason != null)) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        if (review.movementConfirmationRequired() && !Boolean.TRUE.equals(request.movementConfirmed())) {
            throw new BusinessException(ErrorCode.OUTPATIENT_SETTLEMENT_MOVEMENT_REQUIRED);
        }

        if (reason != null) {
            settlementStore.closeAdministratively(visit, actor, reason);
            outpatientAuditRepository.recordCreation(actor, scope.patientId(),
                    "outpatient_administrative_closures", visit, "outpatient_admin_closed");
        }

        BigDecimal balance = state.breakdown().balanceVnd();
        UUID movement = null;

        if (balance.signum() != 0) {
            movement = settlementStore.postMovement(visit, actor, request.requestId(), balance);

            outpatientAuditRepository.recordCreation(
                    actor,
                    scope.patientId(),
                    "outpatient_money_movements",
                    movement,
                    "outpatient_settlement_movement"
            );
        }

        settlementStore.insert(visit, actor, request.requestId(), review.reviewToken(), state, movement);
        outpatientAuditRepository.recordCreation(
                actor,
                scope.patientId(),
                "outpatient_settlements",
                visit,
                "outpatient_settled"
        );

        return new OutpatientWriteResult<>(
                settlementStore.posted(visit).orElseThrow().outcome(),
                false
        );
    }

    private SettlementReview preview(
            UUID visit,
            State state,
            JwtAuthenticationToken authentication
    ) {
        var breakdown = state.breakdown();

        if (state.examCount() == 0) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }

        List<Blocker> blockers = new ArrayList<>();

        boolean completeAllocations = state.examCount() == 1
                && state.roomCount() > 0
                && state.roomCount() == breakdown.allocations().size()
                && state.allocatedVnd().compareTo(breakdown.examinationPaidVnd()) == 0;

        if (!completeAllocations) {
            blockers.add(new Blocker(
                    "EXAMINATION_ALLOCATIONS_INCOMPLETE",
                    null
            ));
        }

        if (state.patientDue().compareTo(MAX_VND) > 0
                || state.previouslyPaid().compareTo(MAX_VND) > 0
                || breakdown.bhytCoveredVnd().compareTo(MAX_VND) > 0
        ) {
            blockers.add(new Blocker("SETTLEMENT_AMOUNT_OUT_OF_RANGE", null));
        }

        if (state.pendingWork()) {
            blockers.add(new Blocker("ANCILLARY_WORK_UNRESOLVED", null));
        }

        boolean administrative = completeAllocations
                && !state.hasAncillary()
                && breakdown.allocations().stream()
                .allMatch(room -> "skipped".equals(room.status()) && !room.careStarted());

        if (administrative) {
            return review(visit, state, ADMINISTRATIVE, null, null, blockers, "blocked");
        }

        var clinical = finalizationService.review(visit, authentication);

        if (!clinical.finalized()) {
            blockers.addAll(clinical.blockers());
            blockers.add(new Blocker(
                    "CLINICAL_SIGNATURE_REQUIRED",
                    clinical.responsibleEncounterId(),
                    "return_to_responsible_doctor"
            ));

            if (clinical.blockers().stream().anyMatch(item -> "NO_COMPLETED_ROOM".equals(item.code()))) {
                blockers.add(new Blocker("POST_CARE_DISPOSITION_REQUIRED", null));
            }
        }

        return review(
                visit,
                state,
                CLINICAL,
                clinical.responsibleEncounterId(),
                clinical.responsibleDoctorId(),
                blockers,
                clinical.finalized() ? "blocked" : "awaiting_clinical_signature"
        );
    }

    private SettlementReview review(
            UUID visit,
            State state,
            String closureType,
            UUID encounter,
            UUID doctor,
            List<Blocker> blockers,
            String blockedStatus
    ) {
        String token = blockers.isEmpty()
                ? OutpatientEvidenceDigest.sha256(visit + ":" + closureType + ":" + state.revision()
                + ":" + objectMapper.writeValueAsString(state.breakdown()))
                : null;

        return new SettlementReview(
                visit, token == null ? blockedStatus : READY,
                closureType,
                encounter,
                doctor,
                token,
                List.copyOf(blockers),
                state.breakdown(),
                null
        );
    }

    private UUID cashier(JwtAuthenticationToken authentication) {
        EncounterAccess.requireRole(authentication, "ROLE_STAFF");
        UUID actor = EncounterAccess.actorId(authentication);

        if (!cashierAssignmentRepository.isCashier(actor, true)) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ACCESS_DENIED);
        }

        return actor;
    }

    private VisitState lockVisit(UUID visit, boolean write) {
        outpatientVisitRepository.lockVisit(visit, write);

        return outpatientVisitRepository.findVisit(visit, false)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
    }

    private String normalizedReason(String reason) {
        if (reason == null) {
            return null;
        }

        if (reason.indexOf(0) >= 0 || reason.isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        return reason.strip();
    }
}
