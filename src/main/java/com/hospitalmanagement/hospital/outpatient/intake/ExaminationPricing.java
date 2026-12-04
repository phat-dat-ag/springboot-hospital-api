package com.hospitalmanagement.hospital.outpatient.intake;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.outpatient.OutpatientAuditRepository;
import com.hospitalmanagement.hospital.outpatient.OutpatientRequestLocks;
import com.hospitalmanagement.hospital.outpatient.OutpatientVisitRepository.VisitState;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.Quote;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.Rate;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.ScheduleRate;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ExaminationPricing {
    private final ExaminationRateStore examinationRateStore;
    private final Clock clinicClock;
    private final OutpatientRequestLocks outpatientRequestLocks;
    private final OutpatientAuditRepository outpatientAuditRepository;

    @Transactional
    public Rate schedule(ScheduleRate request, UUID actor) {
        LocalDate start = request.effectiveFrom();

        if (start.isBefore(LocalDate.now(clinicClock)) || start.getYear() > 9999) {
            throw new BusinessException(ErrorCode.OUTPATIENT_RATE_PERIOD);
        }

        outpatientRequestLocks.lockRequest("examination-rate-schedule", request.paymentCategory().name());

        var latest = examinationRateStore.latestPeriod(request.paymentCategory());

        if (latest.isPresent()) {
            var period = latest.get();

            if (!start.isAfter(LocalDate.now(clinicClock))
                    || !start.isAfter(period.start())
                    || (period.end() != null && start.isBefore(period.end()))
            ) {
                throw new BusinessException(ErrorCode.OUTPATIENT_RATE_PERIOD);
            }

            if (period.end() == null) {
                examinationRateStore.closePeriod(period.id(), start);
            }
        }

        Rate rate = examinationRateStore.insert(request, actor);

        outpatientAuditRepository.recordCreation(
                actor,
                null,
                "examination_rates",
                rate.id(),
                "examination_rate_scheduled"
        );

        return rate;
    }

    public Quote quote(
            VisitState visit,
            List<UUID> roomIds,
            LocalDate date,
            boolean lockRate
    ) {
        List<Rate> effectiveRates = examinationRateStore.effectiveRates(
                visit.category(),
                date,
                lockRate
        );

        if (effectiveRates.isEmpty()) {
            throw new BusinessException(ErrorCode.OUTPATIENT_RATE_MISSING);
        }

        if (effectiveRates.size() != 1) {
            throw new BusinessException(ErrorCode.OUTPATIENT_RATE_AMBIGUOUS);
        }

        Rate rate = effectiveRates.get(0);
        long total;

        try {
            total = Math.multiplyExact(rate.unitPriceVnd(), roomIds.size());
        } catch (ArithmeticException overflow) {
            throw new BusinessException(ErrorCode.OUTPATIENT_AMOUNT_RANGE);
        }

        String canonicalQuote = visit.id()
                + "|" + visit.category()
                + "|" + rate.id()
                + "|" + rate.unitPriceVnd()
                + "|" + roomIds;

        return new Quote(
                rate.id(),
                rate.unitPriceVnd(),
                total,
                digest(canonicalQuote)
        );
    }

    private String digest(String value) {
        try {
            byte[] bytes = value.getBytes(StandardCharsets.UTF_8);

            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 is unavailable", unavailable);
        }
    }
}
