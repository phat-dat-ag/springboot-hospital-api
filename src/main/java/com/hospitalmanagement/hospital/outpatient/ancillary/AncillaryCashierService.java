package com.hospitalmanagement.hospital.outpatient.ancillary;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.logging.ApiTrafficLogging;
import com.hospitalmanagement.hospital.outpatient.CashierAssignmentRepository;
import com.hospitalmanagement.hospital.outpatient.OutpatientAuditRepository;
import com.hospitalmanagement.hospital.outpatient.OutpatientEvidenceDigest;
import com.hospitalmanagement.hospital.outpatient.OutpatientRequestLocks;
import com.hospitalmanagement.hospital.outpatient.OutpatientVisitRepository;
import com.hospitalmanagement.hospital.outpatient.OutpatientWriteResult;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.Approve;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.ApprovedOrder;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.Authorization;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.Balance;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.CashierView;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.Coverage;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.Deposit;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos.DepositRequest;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryFinanceStore.PaidVisit;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
class AncillaryCashierService {
    private final AncillaryOrderStore ancillaryOrderStore;
    private final AncillaryFinanceStore ancillaryFinanceStore;
    private final OutpatientRequestLocks outpatientRequestLocks;
    private final OutpatientAuditRepository outpatientAuditRepository;
    private final CashierAssignmentRepository cashierAssignmentRepository;
    private final OutpatientVisitRepository outpatientVisitRepository;

    @Transactional
    public CashierView view(UUID visit, UUID actor, UUID after, int size) {
        requireCashier(actor);
        outpatientVisitRepository.lockVisit(visit, false);
        PaidVisit paid = paidVisit(visit);
        ancillaryOrderStore.auditRead(
                paid.patientId(), actor, "outpatient_visits", visit, "ancillary_cashier_review"
        );

        return new CashierView(
                visit, paid.category(), paid.revision(), ancillaryFinanceStore.balance(visit),
                ancillaryOrderStore.forVisit(visit, after, size)
        );
    }

    @Transactional
    public OutpatientWriteResult<Authorization> approve(UUID visit, UUID actor, String key, Approve request) {
        requireCashier(actor);
        String explanation = cleanExplanation(request.cashierExplanation());
        outpatientRequestLocks.lockRequest("ancillary-approval", actor + ":" + key);
        outpatientVisitRepository.lockVisit(visit, true);
        PaidVisit paid = paidVisit(visit);

        List<UUID> ids = request.orderIds().stream().distinct().sorted().toList();
        Map<UUID, Coverage> coverage = request.coverage() == null ? Map.of() : request.coverage();
        if (ids.size() != request.orderIds().size()
                || !ids.containsAll(coverage.keySet())
                || coverage.values().stream().anyMatch(item -> item.reference().indexOf(0) >= 0)
        ) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        String digest = digest(visit, request, ids, coverage, explanation);
        var saved = ancillaryFinanceStore.findApproval(actor, key);

        if (saved.isPresent()) {
            var original = saved.get();
            if (!digest.equals(original.digest())) {
                throw new BusinessException(ErrorCode.OUTPATIENT_REQUEST_CONFLICT);
            }

            ApiTrafficLogging.businessDecision("AncillaryCashierService.approve", "replayed");

            return new OutpatientWriteResult<>(ancillaryFinanceStore.withOrders(original.authorization()), true);
        }

        if (paid.finalized() || paid.revision() != request.expectedRevision()) {
            throw new BusinessException(ErrorCode.ANCILLARY_STALE_DECISION);
        }

        List<ApprovedOrder> approved = new ArrayList<>(ids.size());
        for (UUID id : ids) {
            approved.add(confirmOrder(paid, id, coverage.get(id)));
        }

        UUID approval = postDecision(paid, actor, key, digest, request, explanation, approved);
        outpatientAuditRepository.recordCreation(actor, paid.patientId(), "ancillary_authorizations", approval,
                "ancillary_cashier_authorized");

        var posted = ancillaryFinanceStore.findApproval(actor, key).orElseThrow();
        return new OutpatientWriteResult<>(ancillaryFinanceStore.withOrders(posted.authorization()), false);
    }

    @Transactional
    public OutpatientWriteResult<Deposit> deposit(
            UUID visit,
            UUID actor,
            DepositRequest request
    ) {
        requireCashier(actor);

        String reason = cleanExplanation(request.reason());
        String key = "predeposit-" + request.requestId();
        String digest = OutpatientEvidenceDigest.sha256(
                visit + ":" + request.expectedRevision() + ":"
                        + request.receivedVnd() + ":" + reason
        );

        outpatientRequestLocks.lockRequest("ancillary-deposit", actor + ":" + key);
        outpatientVisitRepository.lockVisit(visit, true);

        PaidVisit paid = paidVisit(visit);

        var saved = ancillaryFinanceStore.findDeposit(actor, key);

        if (saved.isPresent()) {
            if (!digest.equals(saved.get().digest())) {
                throw new BusinessException(ErrorCode.OUTPATIENT_REQUEST_CONFLICT);
            }

            return new OutpatientWriteResult<>(saved.get().deposit(), true);
        }

        if (paid.finalized() || paid.revision() != request.expectedRevision()) {
            throw new BusinessException(ErrorCode.ANCILLARY_STALE_DECISION);
        }

        String kind = depositKind(ancillaryFinanceStore.balance(visit));

        UUID payment = ancillaryFinanceStore.postMoney(
                actor, visit, key, kind, request.receivedVnd(), reason, digest
        );

        outpatientAuditRepository.recordCreation(
                actor, paid.patientId(), "outpatient_money_movements", payment, kind
        );

        return new OutpatientWriteResult<>(
                ancillaryFinanceStore.findDeposit(actor, key).orElseThrow().deposit(),
                false
        );
    }

    private ApprovedOrder confirmOrder(PaidVisit paid, UUID id, Coverage basis) {
        var order = ancillaryOrderStore.find(id)
                .filter(item -> item.order().visitId().equals(paid.id()))
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND))
                .order();

        if (!"ordered".equals(order.status()) || order.authorizationId() != null) {
            throw new BusinessException(ErrorCode.ANCILLARY_ORDER_STATE);
        }

        if ("service".equals(paid.category())) {
            if (basis != null) {
                throw new BusinessException(ErrorCode.INVALID_REQUEST);
            }
            return new ApprovedOrder(id, order.priceVnd(), null);
        }

        if (order.service().bhytCoverageBasisPoints() != null) {
            long proposed = order.estimatedPatientPayVnd();

            String reference = order.service().tariffCoverageReference();

            if (basis != null && (basis.patientPayVnd() != proposed
                    || !reference.equals(basis.reference().strip()))
            ) {
                throw new BusinessException(ErrorCode.INVALID_REQUEST);
            }

            return new ApprovedOrder(id, proposed, reference);
        }

        if (basis == null) {
            throw new BusinessException(ErrorCode.ANCILLARY_PATIENT_PAY_UNKNOWN);
        }

        if (basis.patientPayVnd() > order.priceVnd()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        return new ApprovedOrder(id, basis.patientPayVnd(), basis.reference().strip());
    }

    private UUID postDecision(
            PaidVisit paid,
            UUID actor,
            String key,
            String digest,
            Approve request,
            String explanation,
            List<ApprovedOrder> ordersToCover
    ) {
        BigDecimal assessed = ordersToCover.stream()
                .map(order -> BigDecimal.valueOf(order.patientPayVnd()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        var balance = ancillaryFinanceStore.balance(paid.id());
        if (balance.availableVnd() == null) {
            throw new BusinessException(ErrorCode.ANCILLARY_PATIENT_PAY_UNKNOWN);
        }

        BigDecimal need = assessed.signum() == 0
                ? BigDecimal.ZERO
                : assessed.subtract(balance.availableVnd()).max(BigDecimal.ZERO);

        long received = request.receivedVnd();
        int comparison = BigDecimal.valueOf(received).compareTo(need);
        boolean deferred = Boolean.TRUE.equals(request.deferToSettlement());

        if ((comparison < 0) != deferred
                || (comparison != 0 && explanation == null)
                || (assessed.signum() == 0 && received != 0)
                || (assessed.signum() == 0 && deferred)
                || assessed.compareTo(BigDecimal.valueOf(Long.MAX_VALUE)) > 0
        ) {
            throw new BusinessException(ErrorCode.ANCILLARY_DEPOSIT_AMOUNT);
        }

        UUID approval = UUID.randomUUID();
        UUID payment = null;
        if (received > 0) {
            String kind = depositKind(balance);
            payment = ancillaryFinanceStore.postMoney(
                    actor,
                    paid.id(),
                    "ancillary-" + approval,
                    kind,
                    received,
                    explanation,
                    null
            );

            outpatientAuditRepository.recordCreation(
                    actor,
                    paid.patientId(),
                    "outpatient_money_movements",
                    payment,
                    kind
            );
        }

        String decision = assessed.signum() == 0
                ? "no_patient_due"
                : payment == null ? "existing_balance" : "funded";
        ApiTrafficLogging.businessDecision("AncillaryCashierService.approve", decision);
        ancillaryFinanceStore.approve(
                approval, paid.id(), actor, key, digest, decision, assessed.longValueExact(),
                payment, explanation, deferred
        );

        for (ApprovedOrder order : ordersToCover) {
            ancillaryFinanceStore.cover(approval, paid.id(), order);
        }

        return approval;
    }

    private String depositKind(Balance balance) {
        return balance.depositsVnd().add(balance.topUpsVnd()).signum() == 0
                ? "ancillary_deposit"
                : "ancillary_top_up";
    }

    private String cleanExplanation(String explanation) {
        if (explanation == null) {
            return null;
        }

        if (explanation.indexOf(0) >= 0 || explanation.isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        return explanation.strip();
    }

    private PaidVisit paidVisit(UUID visit) {
        return ancillaryFinanceStore.paidVisit(visit)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
    }

    private void requireCashier(UUID actor) {
        if (!cashierAssignmentRepository.isCashier(actor, true)) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ACCESS_DENIED);
        }
    }

    private String digest(
            UUID visit,
            Approve request,
            List<UUID> ids,
            Map<UUID, Coverage> coverage,
            String explanation
    ) {
        StringBuilder value = new StringBuilder(visit.toString())
                .append('|').append(request.expectedRevision())
                .append('|').append(request.receivedVnd());

        for (UUID id : ids) {
            value.append('|').append(id);
            Coverage basis = coverage.get(id);
            if (basis != null) {
                String reference = basis.reference().strip();
                value.append(':').append(basis.patientPayVnd())
                        .append(':').append(reference.length()).append(':').append(reference);
            }
        }

        boolean deferred = Boolean.TRUE.equals(request.deferToSettlement());
        if (explanation != null || deferred) {
            value.append('|').append(deferred).append(':').append(explanation);
        }

        return OutpatientEvidenceDigest.sha256(value.toString());
    }
}
