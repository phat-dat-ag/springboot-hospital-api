package com.hospitalmanagement.hospital.outpatient.pharmacy;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.encounter.service.EncounterAccess;
import com.hospitalmanagement.hospital.outpatient.OutpatientRequestLocks;
import com.hospitalmanagement.hospital.outpatient.OutpatientWriteResult;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.ConfigureProduct;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.ProductPrice;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.ReceiveStock;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyDtos.StockReceipt;

import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class PharmacyInventoryService {
    private final PharmacyInventoryStore pharmacyInventoryStore;
    private final OutpatientRequestLocks outpatientRequestLocks;
    private final Clock clinicClock;

    @Transactional
    public ProductPrice configure(
            UUID medication,
            ConfigureProduct request,
            JwtAuthenticationToken authentication
    ) {
        EncounterAccess.requireRole(authentication, "ROLE_ADMIN");
        UUID actor = EncounterAccess.actorId(authentication);
        String unit = clean(request.stockUnit());

        if (!pharmacyInventoryStore.activeMedication(medication)) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }

        return pharmacyInventoryStore.configure(medication, unit, request.unitPriceVnd(), actor)
                .orElseThrow(
                        () -> new BusinessException(ErrorCode.PHARMACY_STOCK_UNIT_CONFLICT)
                );
    }

    @Transactional
    public OutpatientWriteResult<StockReceipt> receive(
            UUID medication,
            ReceiveStock request,
            JwtAuthenticationToken authentication
    ) {
        EncounterAccess.requireRole(authentication, "ROLE_ADMIN");
        UUID actor = EncounterAccess.actorId(authentication);
        UUID key = request.requestId();
        String number = clean(request.lotNumber());

        outpatientRequestLocks.lockRequest("pharmacy-stock-receipt", actor + ":" + key);

        var posted = pharmacyInventoryStore.receipt(actor, key);

        if (posted.isPresent()) {
            StockReceipt receipt = posted.get();

            if (!receipt.medicationId().equals(medication)
                    || !receipt.lotNumber().equals(number)
                    || !receipt.expiresOn().equals(request.expiresOn())
                    || receipt.quantity().compareTo(request.quantity()) != 0
            ) {
                throw new BusinessException(ErrorCode.OUTPATIENT_REQUEST_CONFLICT);
            }

            return new OutpatientWriteResult<>(receipt, true);
        }

        if (
                request.expiresOn().isBefore(LocalDate.now(clinicClock))
                        || request.expiresOn().getYear() > 9999
        ) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        if (pharmacyInventoryStore.prices(List.of(medication), true).isEmpty()) {
            throw new BusinessException(ErrorCode.PHARMACY_PRODUCT_UNAVAILABLE);
        }

        var lot = pharmacyInventoryStore.stockLot(medication, number, request.expiresOn());

        if (!lot.expiresOn().equals(request.expiresOn())) {
            throw new BusinessException(ErrorCode.PHARMACY_LOT_CONFLICT);
        }

        pharmacyInventoryStore.receive(lot, actor, key, request.quantity());

        return new OutpatientWriteResult<>(
                pharmacyInventoryStore.receipt(actor, key).orElseThrow(),
                false
        );
    }

    private static String clean(String value) {
        if (value.indexOf(0) >= 0 || value.isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        return value.strip();
    }
}
