package com.hospitalmanagement.hospital.outpatient.pharmacy;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.common.response.APIError;
import com.hospitalmanagement.hospital.encounter.service.EncounterAccess;
import com.hospitalmanagement.hospital.outpatient.OutpatientAuditRepository;
import com.hospitalmanagement.hospital.outpatient.OutpatientEvidenceDigest;
import com.hospitalmanagement.hospital.outpatient.OutpatientRequestLocks;
import com.hospitalmanagement.hospital.outpatient.OutpatientVisitRepository;
import com.hospitalmanagement.hospital.outpatient.OutpatientVisitRepository.VisitState;
import com.hospitalmanagement.hospital.outpatient.OutpatientWriteResult;
import com.hospitalmanagement.hospital.outpatient.VisitLookupRequest;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.ConfirmPurchase;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.ItemIssue;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.PharmacyPrescription;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.PrescribedLine;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.PrescriptionPage;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.PricedLine;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.ProductPrice;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.PurchaseReview;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.SaleReceipt;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.SettledVisitPage;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.SettledVisitSummary;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyInventoryStore.StockLot;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyStore.PrescriptionHeader;

import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class PharmacyService {
    private static final String SIGNED = "signed";
    private static final BigDecimal MAX_VND = BigDecimal.valueOf(Long.MAX_VALUE);

    private final PharmacyStore pharmacyStore;
    private final PharmacyInventoryStore pharmacyInventoryStore;
    private final OutpatientVisitRepository outpatientVisitRepository;
    private final OutpatientAuditRepository outpatientAuditRepository;
    private final OutpatientRequestLocks outpatientRequestLocks;
    private final ObjectMapper objectMapper;
    private final Clock clinicClock;

    @Transactional
    public SettledVisitPage lookupVisits(
            VisitLookupRequest request,
            JwtAuthenticationToken authentication
    ) {
        UUID actor = pharmacist(authentication);
        var rows = outpatientVisitRepository.findSettledForPharmacy(request);
        int size = request.size();

        var visits = rows.stream().limit(size).map(row -> {
            outpatientAuditRepository.recordRead(
                    actor,
                    row.patientId(),
                    "outpatient_visits",
                    row.visitId(),
                    "pharmacy_visit_lookup"
            );

            return new SettledVisitSummary(
                    row.visitId(),
                    row.registrationDate(),
                    row.number(),
                    row.settledAt().toInstant()
            );
        }).toList();

        return new SettledVisitPage(
                visits,
                rows.size() > size ? rows.get(size - 1).visitId() : null
        );
    }

    @Transactional
    public PrescriptionPage prescriptions(
            UUID visit,
            UUID after,
            int size,
            JwtAuthenticationToken authentication
    ) {
        UUID actor = pharmacist(authentication);

        VisitState scope = settledVisit(visit, false);

        List<PrescriptionHeader> rows = pharmacyStore.signedPrescriptions(visit, after, size + 1);

        boolean hasMore = rows.size() > size;

        List<PrescriptionHeader> visible = hasMore ? rows.subList(0, size) : rows;

        var items = pharmacyStore.prescribedItems(visible.stream().map(PrescriptionHeader::id).toList());

        List<PharmacyPrescription> result = visible.stream()
                .map(header -> purchaseView(header, items.getOrDefault(header.id(), List.of())))
                .toList();

        outpatientAuditRepository.recordRead(
                actor,
                scope.patientId(),
                "outpatient_visits",
                visit,
                "pharmacy_prescriptions_read"
        );

        return new PrescriptionPage(result, hasMore ? visible.get(size - 1).id() : null);
    }

    @Transactional
    public PurchaseReview review(
            UUID visit,
            UUID prescription,
            JwtAuthenticationToken authentication
    ) {
        UUID actor = pharmacist(authentication);

        VisitState scope = settledVisit(visit, false);

        PrescriptionHeader header = prescription(visit, prescription, false);

        requireAvailable(header);

        PurchaseReview review = plan(visit, header, LocalDate.now(clinicClock), false).review();

        outpatientAuditRepository.recordRead(
                actor,
                scope.patientId(),
                "prescriptions",
                prescription,
                "pharmacy_purchase_reviewed"
        );

        return review;
    }

    @Transactional
    public OutpatientWriteResult<SaleReceipt> confirm(
            UUID visit,
            UUID prescription,
            ConfirmPurchase request,
            JwtAuthenticationToken authentication
    ) {
        UUID actor = pharmacist(authentication);

        outpatientRequestLocks.lockRequest("pharmacy-sale", actor + ":" + request.requestId());

        VisitState scope = settledVisit(visit, true);

        var posted = pharmacyStore.saleRequest(actor, request.requestId());

        if (posted.isPresent()) {
            var original = posted.get();

            if (
                    !visit.equals(original.visitId())
                            || !prescription.equals(original.prescriptionId())
                            || !request.reviewToken().equals(original.reviewToken())
            ) {
                throw new BusinessException(ErrorCode.OUTPATIENT_REQUEST_CONFLICT);
            }

            return new OutpatientWriteResult<>(auditedReceipt(scope, actor, original.id()), true);
        }

        PrescriptionHeader header = prescription(visit, prescription, true);

        requireAvailable(header);

        LocalDate date = LocalDate.now(clinicClock);

        var plan = plan(visit, header, date, true);

        PurchaseReview review = plan.review();

        if (
                review.reviewToken() != null
                        && !request.reviewToken().equals(review.reviewToken())
        ) {
            throw new BusinessException(ErrorCode.PHARMACY_REVIEW_STALE);
        }

        if (!review.canPurchase()) {
            throw unavailable(review.blockers());
        }

        UUID sale = pharmacyStore.openSale(
                visit, header, actor, request.requestId(), request.reviewToken(), date
        );

        dispense(sale, actor, plan);

        pharmacyStore.postSale(sale, review.totalVnd().longValueExact());
        outpatientAuditRepository.recordCreation(
                actor,
                scope.patientId(),
                "pharmacy_sales",
                sale,
                "pharmacy_prescription_dispensed"
        );

        return new OutpatientWriteResult<>(pharmacyStore.receipt(sale), false);
    }

    @Transactional
    public SaleReceipt receipt(
            UUID visit,
            UUID prescription,
            JwtAuthenticationToken authentication
    ) {
        UUID actor = pharmacist(authentication);

        VisitState scope = settledVisit(visit, false);

        PrescriptionHeader header = prescription(visit, prescription, false);

        if (header.completedAt() == null) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }

        return auditedReceipt(scope, actor, header.saleId());
    }

    private PurchasePlan plan(
            UUID visit,
            PrescriptionHeader header,
            LocalDate date,
            boolean lock
    ) {
        List<PrescribedLine> items = pharmacyStore.prescribedItems(List.of(header.id()))
                .getOrDefault(header.id(), List.of());
        List<UUID> medications = items.stream().map(item -> item.medication().id()).distinct().toList();
        List<ProductPrice> priced = pharmacyInventoryStore.prices(medications, lock);
        Map<UUID, ProductPrice> byMedication = priced.stream()
                .collect(Collectors.toMap(ProductPrice::medicationId, Function.identity()));
        Map<UUID, List<StockLot>> lots = pharmacyInventoryStore.eligibleLots(medications, date)
                .stream()
                .collect(Collectors.groupingBy(StockLot::medicationId));

        List<ItemIssue> blockers = new ArrayList<>();
        List<PricedLine> prices = priceLines(items, byMedication, blockers);
        BigDecimal total = total(prices, blockers);
        String token = null;

        if (total != null) {
            token = OutpatientEvidenceDigest.sha256(
                    visit + ":" + header.id() + ":" + header.signedAt()
                            + ":" + objectMapper.writeValueAsString(priced)
                            + ":" + objectMapper.writeValueAsString(prices)
            );
        }

        checkStock(prices, lots, blockers);

        PurchaseReview review = new PurchaseReview(
                visit, purchaseView(header, items), prices, total,
                List.copyOf(blockers), blockers.isEmpty(), token
        );

        return new PurchasePlan(review, lots);
    }

    private static List<PricedLine> priceLines(
            List<PrescribedLine> items,
            Map<UUID, ProductPrice> products,
            List<ItemIssue> blockers
    ) {
        List<PricedLine> lines = new ArrayList<>();

        for (PrescribedLine item : items) {
            ProductPrice product = products.get(item.medication().id());

            if (product == null) {
                blockers.add(new ItemIssue(
                        item.itemId(),
                        "PHARMACY_PRICE_UNAVAILABLE",
                        "Configure a price for this active medication."
                ));

                lines.add(new PricedLine(item, null, null));

                continue;
            }

            long unitPrice = product.unitPriceVnd();

            BigDecimal extension = null;

            if (!product.stockUnit().equals(item.quantityUnit())) {
                blockers.add(new ItemIssue(
                        item.itemId(),
                        "PHARMACY_STOCK_UNIT_MISMATCH",
                        "Prescribed unit must match the stock unit " + product.stockUnit() + "."
                ));
            } else {
                extension = item.quantity().multiply(BigDecimal.valueOf(unitPrice));

                if (extension.stripTrailingZeros().scale() > 0) {
                    blockers.add(new ItemIssue(
                            item.itemId(),
                            "PHARMACY_FRACTIONAL_VND",
                            "This quantity and price must produce a whole-VND line total."
                    ));

                    extension = null;
                }
            }

            lines.add(new PricedLine(item, unitPrice, extension));
        }

        return List.copyOf(lines);
    }

    private static BigDecimal total(List<PricedLine> prices, List<ItemIssue> blockers) {
        if (prices.isEmpty()) {
            blockers.add(new ItemIssue(
                    null,
                    "PHARMACY_EMPTY_PRESCRIPTION",
                    "The signed prescription has no items."
            ));

            return null;
        }

        if (!blockers.isEmpty()) {
            return null;
        }

        BigDecimal total = prices.stream().map(PricedLine::lineTotalVnd)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        if (total.compareTo(MAX_VND) > 0) {
            blockers.add(new ItemIssue(
                    null,
                    "PHARMACY_AMOUNT_OUT_OF_RANGE",
                    "The complete prescription exceeds the supported VND amount."
            ));

            return null;
        }

        return total;
    }

    private static void checkStock(
            List<PricedLine> prices,
            Map<UUID, List<StockLot>> lots,
            List<ItemIssue> blockers
    ) {
        Map<UUID, BigDecimal> required = new HashMap<>();

        for (PricedLine priced : prices) {
            PrescribedLine item = priced.item();

            if (priced.lineTotalVnd() != null) {
                required.merge(item.medication().id(), item.quantity(), BigDecimal::add);
            }
        }

        Map<UUID, BigDecimal> shortages = new HashMap<>();

        required.forEach((medication, quantity) -> {
            BigDecimal available = lots.getOrDefault(medication, List.of()).stream()
                    .map(StockLot::onHand)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);

            if (available.compareTo(quantity) < 0) {
                shortages.put(medication, available);
            }
        });

        for (PricedLine priced : prices) {
            PrescribedLine item = priced.item();

            UUID medication = item.medication().id();

            if (priced.lineTotalVnd() != null && shortages.containsKey(medication)) {
                String message = "Combined requirement is " + required.get(medication).toPlainString()
                        + " " + item.quantityUnit() + ". Eligible stock is "
                        + shortages.get(medication).toPlainString() + ".";
                blockers.add(new ItemIssue(item.itemId(), "PHARMACY_INSUFFICIENT_STOCK", message));
            }
        }
    }

    private void dispense(UUID sale, UUID actor, PurchasePlan plan) {
        Map<UUID, BigDecimal> remaining = new HashMap<>();

        for (PricedLine line : plan.review().prices()) {
            PrescribedLine item = line.item();

            pharmacyStore.recordLine(sale, plan.review().prescription().prescriptionId(), line);

            BigDecimal needed = item.quantity();

            for (StockLot lot : plan.lots().getOrDefault(item.medication().id(), List.of())) {
                BigDecimal available = remaining.getOrDefault(lot.id(), lot.onHand());
                BigDecimal used = needed.min(available);

                if (used.signum() > 0) {
                    pharmacyInventoryStore.dispense(sale, item.itemId(), lot, used, actor);
                    remaining.put(lot.id(), available.subtract(used));
                    needed = needed.subtract(used);
                }

                if (needed.signum() == 0) {
                    break;
                }
            }

            if (needed.signum() != 0) {
                throw new IllegalStateException("Locked pharmacy stock no longer covers the sale");
            }
        }
    }

    private UUID pharmacist(JwtAuthenticationToken authentication) {
        EncounterAccess.requireRole(authentication, "ROLE_STAFF");
        UUID actor = EncounterAccess.actorId(authentication);

        if (!pharmacyStore.isAssigned(actor, true)) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ACCESS_DENIED);
        }

        return actor;
    }

    private VisitState settledVisit(UUID visit, boolean write) {
        outpatientVisitRepository.lockVisit(visit, write);
        VisitState scope = outpatientVisitRepository.findVisit(visit, false)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));

        if (!pharmacyStore.isSettled(visit)) {
            throw new BusinessException(ErrorCode.PHARMACY_SETTLEMENT_REQUIRED);
        }

        return scope;
    }

    private PrescriptionHeader prescription(UUID visit, UUID prescription, boolean lock) {
        return pharmacyStore.prescription(visit, prescription, lock)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
    }

    private static void requireAvailable(PrescriptionHeader header) {
        if (header.completedAt() != null) {
            throw new BusinessException(ErrorCode.PHARMACY_ALREADY_DISPENSED);
        }

        if (!SIGNED.equals(header.status())) {
            throw new BusinessException(ErrorCode.PHARMACY_PRESCRIPTION_INELIGIBLE);
        }

        if (header.saleId() != null) {
            throw new BusinessException(ErrorCode.PHARMACY_SALE_PENDING);
        }
    }

    private SaleReceipt auditedReceipt(VisitState scope, UUID actor, UUID sale) {
        SaleReceipt receipt = pharmacyStore.receipt(sale);

        outpatientAuditRepository.recordRead(
                actor, scope.patientId(), "pharmacy_sales", sale, "pharmacy_receipt_read"
        );

        return receipt;
    }

    private static BusinessException unavailable(List<ItemIssue> blockers) {
        var details = blockers.stream().map(issue -> new APIError.ErrorDetail(
                issue.itemId() == null ? "items" : "items." + issue.itemId(),
                issue.code(),
                issue.message()
        )).toList();

        return new BusinessException(
                ErrorCode.PHARMACY_ITEMS_UNAVAILABLE,
                new APIError(details)
        );
    }

    private static PharmacyPrescription purchaseView(PrescriptionHeader header, List<PrescribedLine> items) {
        String status = "available";

        if (header.completedAt() != null) {
            status = "dispensed";
        } else if (header.saleId() != null) {
            status = "sale_pending";
        }

        return new PharmacyPrescription(
                header.id(), header.number(), header.encounterId(), header.roomId(), header.roomCode(),
                header.roomName(), header.signedAt(), status, header.saleId(), List.copyOf(items)
        );
    }

    private record PurchasePlan(
            PurchaseReview review,

            Map<UUID, List<StockLot>> lots
    ) {
    }
}
