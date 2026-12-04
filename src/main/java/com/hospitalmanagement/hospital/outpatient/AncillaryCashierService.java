package com.hospitalmanagement.hospital.outpatient;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.outpatient.AncillaryDtos.Approve;
import com.hospitalmanagement.hospital.outpatient.AncillaryDtos.ApprovedOrder;
import com.hospitalmanagement.hospital.outpatient.AncillaryDtos.Authorization;
import com.hospitalmanagement.hospital.outpatient.AncillaryDtos.CashierView;
import com.hospitalmanagement.hospital.outpatient.AncillaryDtos.Coverage;
import com.hospitalmanagement.hospital.outpatient.AncillaryFinanceStore.PaidVisit;
import com.hospitalmanagement.hospital.outpatient.IntakeDtos.WriteResult;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
class AncillaryCashierService {
    private final IntakeStore intake;
    private final RoomCareStore rooms;
    private final AncillaryOrderStore orders;
    private final AncillaryFinanceStore finance;

    @Transactional
    public CashierView view(UUID visit, UUID actor, UUID after, int size) {
        requireCashier(actor);
        rooms.lockVisit(visit, false);
        PaidVisit paid = paidVisit(visit);
        orders.auditRead(
                paid.patientId(), actor, "outpatient_visits", visit, "ancillary_cashier_review"
        );

        return new CashierView(
                visit, paid.category(), paid.revision(), finance.balance(visit),
                orders.forVisit(visit, after, size)
        );
    }

    @Transactional
    public WriteResult<Authorization> approve(UUID visit, UUID actor, String key, Approve request) {
        requireCashier(actor);
        intake.lockRequest("ancillary-approval", actor + ":" + key);
        rooms.lockVisit(visit, true);
        PaidVisit paid = paidVisit(visit);

        List<UUID> ids = request.orderIds().stream().distinct().sorted().toList();
        Map<UUID, Coverage> coverage = request.coverage() == null ? Map.of() : request.coverage();
        if (ids.size() != request.orderIds().size()
                || !ids.containsAll(coverage.keySet())
                || coverage.values().stream().anyMatch(item -> item.reference().indexOf(0) >= 0)
        ) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        String digest = digest(visit, request, ids, coverage);
        var saved = finance.findApproval(actor, key);

        if (saved.isPresent()) {
            var original = saved.get();
            if (!digest.equals(original.digest())) {
                throw new BusinessException(ErrorCode.OUTPATIENT_REQUEST_CONFLICT);
            }

            return new WriteResult<>(finance.withOrders(original.authorization()), true);
        }

        if (paid.finalized() || paid.revision() != request.expectedRevision()) {
            throw new BusinessException(ErrorCode.ANCILLARY_STALE_DECISION);
        }

        List<ApprovedOrder> approved = new ArrayList<>(ids.size());
        for (UUID id : ids) {
            approved.add(confirmOrder(paid, id, coverage.get(id)));
        }

        UUID approval = postDecision(paid, actor, key, digest, request.receivedVnd(), approved);
        intake.audit(actor, paid.patientId(), "ancillary_authorizations", approval,
                "ancillary_cashier_authorized");

        var posted = finance.findApproval(actor, key).orElseThrow();
        return new WriteResult<>(finance.withOrders(posted.authorization()), false);
    }

    private ApprovedOrder confirmOrder(PaidVisit paid, UUID id, Coverage basis) {
        var order = orders.find(id)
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
            long received,
            List<ApprovedOrder> ordersToCover
    ) {
        BigDecimal assessed = ordersToCover.stream()
                .map(order -> BigDecimal.valueOf(order.patientPayVnd()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        var balance = finance.balance(paid.id());
        if (balance.availableVnd() == null) {
            throw new BusinessException(ErrorCode.ANCILLARY_PATIENT_PAY_UNKNOWN);
        }

        BigDecimal need = assessed.subtract(balance.availableVnd()).max(BigDecimal.ZERO);
        if ((need.signum() == 0 && received != 0)
                || need.compareTo(BigDecimal.valueOf(received)) > 0
                || (assessed.signum() == 0 && received != 0)
                || assessed.compareTo(BigDecimal.valueOf(Long.MAX_VALUE)) > 0
        ) {
            throw new BusinessException(ErrorCode.ANCILLARY_DEPOSIT_AMOUNT);
        }

        UUID approval = UUID.randomUUID();
        UUID payment = null;
        if (received > 0) {
            String kind = balance.depositsVnd().add(balance.topUpsVnd()).signum() == 0
                    ? "ancillary_deposit"
                    : "ancillary_top_up";
            payment = finance.postMoney(actor, paid.id(), approval, kind, received);
            intake.audit(actor, paid.patientId(), "outpatient_money_movements", payment, kind);
        }

        String decision = assessed.signum() == 0
                ? "no_patient_due"
                : payment == null ? "existing_balance" : "funded";
        finance.approve(
                approval, paid.id(), actor, key, digest, decision, assessed.longValueExact(),
                payment
        );

        for (ApprovedOrder order : ordersToCover) {
            finance.cover(approval, paid.id(), order);
        }

        return approval;
    }

    private PaidVisit paidVisit(UUID visit) {
        return finance.paidVisit(visit)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
    }

    private void requireCashier(UUID actor) {
        if (!intake.isCashier(actor, true)) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ACCESS_DENIED);
        }
    }

    private String digest(
            UUID visit,
            Approve request,
            List<UUID> ids,
            Map<UUID, Coverage> coverage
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

        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 is unavailable", failure);
        }
    }
}
