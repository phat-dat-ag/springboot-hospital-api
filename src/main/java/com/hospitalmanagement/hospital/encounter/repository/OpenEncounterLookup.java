package com.hospitalmanagement.hospital.encounter.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class OpenEncounterLookup {
    private final JdbcClient jdbc;
    private final Clock clinicClock;

    public boolean exists(UUID patientId, LocalDate day) {
        var zone = clinicClock.getZone();
        var start = day.atStartOfDay(zone).toInstant().atOffset(ZoneOffset.UTC);
        var end = day.plusDays(1).atStartOfDay(zone).toInstant().atOffset(ZoneOffset.UTC);

        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM medical_encounters
                            WHERE patient_id = :patient
                              AND status IN ('scheduled', 'arrived', 'in_progress')
                              AND COALESCE(scheduled_at, created_at) >= :start
                              AND COALESCE(scheduled_at, created_at) < :end
                        )
                        """)
                .param("patient", patientId)
                .param("start", start)
                .param("end", end)
                .query(Boolean.class)
                .single();
    }
}
