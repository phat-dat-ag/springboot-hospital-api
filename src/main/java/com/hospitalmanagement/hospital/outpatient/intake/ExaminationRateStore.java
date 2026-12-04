package com.hospitalmanagement.hospital.outpatient.intake;

import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.PaymentCategory;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.Rate;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.ScheduleRate;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class ExaminationRateStore {
    private final JdbcClient jdbc;

    public List<Rate> effectiveRates(PaymentCategory category, LocalDate date, boolean lock) {
        String lockingClause = lock ? " FOR SHARE" : "";

        return jdbc.sql("""
                        SELECT id, lower(effective_dates) AS starts, unit_price_vnd
                        FROM examination_rates
                        WHERE payment_category = :category AND effective_dates @> :date
                        LIMIT 2
                        """ + lockingClause)
                .param("category", category.databaseValue())
                .param("date", date)
                .query((row, index) -> new Rate(
                        row.getObject("id", UUID.class),
                        category,
                        row.getObject("starts", LocalDate.class),
                        row.getLong("unit_price_vnd")
                ))
                .list();
    }

    public Optional<RatePeriod> latestPeriod(PaymentCategory category) {
        return jdbc.sql("""
                        SELECT id, lower(effective_dates) AS starts, upper(effective_dates) AS ends
                        FROM examination_rates WHERE payment_category = :category
                        ORDER BY lower(effective_dates) DESC LIMIT 1 FOR UPDATE
                        """)
                .param("category", category.databaseValue())
                .query((row, index) -> new RatePeriod(
                        row.getObject("id", UUID.class),
                        row.getObject("starts", LocalDate.class),
                        row.getObject("ends", LocalDate.class)
                ))
                .optional();
    }

    public void closePeriod(UUID id, LocalDate end) {
        jdbc.sql("""
                        UPDATE examination_rates
                        SET effective_dates = daterange(lower(effective_dates), :end, '[)')
                        WHERE id = :id
                        """)
                .param("end", end)
                .param("id", id)
                .update();
    }

    public Rate insert(ScheduleRate request, UUID actor) {
        UUID id = jdbc.sql("""
                        INSERT INTO examination_rates(
                            payment_category, effective_dates, unit_price_vnd, recorded_by_user_id
                        )
                        VALUES (:category, daterange(:start, NULL, '[)'), :price, :actor)
                        RETURNING id
                        """)
                .param("category", request.paymentCategory().databaseValue())
                .param("start", request.effectiveFrom())
                .param("price", request.unitPriceVnd())
                .param("actor", actor)
                .query(UUID.class)
                .single();

        return new Rate(
                id,
                request.paymentCategory(),
                request.effectiveFrom(),
                request.unitPriceVnd()
        );
    }

    public record RatePeriod(
        UUID id,
        LocalDate start,
        LocalDate end
    ) {
    }
}
