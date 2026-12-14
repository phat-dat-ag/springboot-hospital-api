package com.hospitalmanagement.hospital.patient.portal;

import com.hospitalmanagement.hospital.patient.portal.PatientPortalDtos.Profile;
import com.hospitalmanagement.hospital.patient.portal.PatientPortalDtos.Room;
import com.hospitalmanagement.hospital.patient.portal.PatientPortalDtos.Visit;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class PatientPortalRepository {
    // Evaluate the signed room snapshot using the same outcome rule as finalization.
    private static final String VISIT_COLUMNS = """
            SELECT v.id,
                   COALESCE(v.registration_date, timezone(:zone,
                       COALESCE(legacy.started_at, legacy.scheduled_at, v.created_at))::date)
                       AS visit_date,
                   CASE WHEN closure.visit_id IS NOT NULL THEN 'administratively_closed'
                        WHEN finalization.visit_id IS NOT NULL THEN 'finalized'
                        ELSE COALESCE(legacy.status, 'open')
                   END AS status,
                   CASE WHEN finalization.visit_id IS NULL THEN NULL
                        WHEN finalization.evidence @>
                            '{"rooms":[{"status":"left_during_care"}]}'::jsonb
                            THEN 'incomplete_care'
                        ELSE 'completed_care'
                   END AS clinical_outcome
            """;

    private static final String VISIT_SCOPE = """
            FROM outpatient_visits v
            LEFT JOIN medical_encounters legacy ON legacy.id = v.id AND legacy.room_id IS NULL
            LEFT JOIN outpatient_administrative_closures closure ON closure.visit_id = v.id
            LEFT JOIN outpatient_finalizations finalization ON finalization.visit_id = v.id
            WHERE v.patient_id = :patient
              AND (v.registration_date IS NOT NULL OR legacy.status <> 'entered_in_error')
            """;

    private final JdbcClient jdbcClient;

    public Optional<LinkedChart> findChart(UUID actor) {
        return jdbcClient.sql("""
                        SELECT id, family_name, given_name, date_of_birth, sex_at_birth
                        FROM patients
                        WHERE external_user_id = :actor AND deleted_at IS NULL
                        """)
                .param("actor", actor)
                .query((row, index) -> new LinkedChart(
                        row.getObject("id", UUID.class),
                        new Profile(
                                row.getString("family_name"),
                                row.getString("given_name"),
                                row.getObject("date_of_birth", LocalDate.class),
                                row.getString("sex_at_birth")
                        )
                ))
                .optional();
    }

    public List<Visit> findVisits(UUID patient, String zone, long offset, int limit) {
        return jdbcClient.sql(VISIT_COLUMNS + VISIT_SCOPE + """
                        ORDER BY v.created_at DESC, v.id
                        LIMIT :limit OFFSET :offset
                        """)
                .param("patient", patient)
                .param("zone", zone)
                .param("offset", offset)
                .param("limit", limit)
                .query((row, index) -> mapVisit(row))
                .list();
    }

    public Optional<VisitSummary> findSummary(UUID patient, String zone, UUID visit) {
        return jdbcClient.sql(VISIT_COLUMNS + ", finalization.conclusion\n"
                        + VISIT_SCOPE + " AND v.id = :visit")
                .param("patient", patient)
                .param("zone", zone)
                .param("visit", visit)
                .query((row, index) -> new VisitSummary(
                        mapVisit(row),
                        row.getString("conclusion")
                ))
                .optional();
    }

    public List<Room> findRooms(UUID patient, UUID visit) {
        return jdbcClient.sql("""
                        SELECT r.name, e.status
                        FROM medical_encounters e
                        JOIN outpatient_rooms r ON r.id = e.room_id
                        WHERE e.visit_id = :visit AND e.patient_id = :patient
                          AND e.status <> 'entered_in_error'
                        ORDER BY e.created_at, e.id
                        """)
                .param("patient", patient)
                .param("visit", visit)
                .query(Room.class)
                .list();
    }

    private static Visit mapVisit(ResultSet row) throws SQLException {
        return new Visit(
                row.getObject("id", UUID.class),
                row.getObject("visit_date", LocalDate.class),
                row.getString("status"),
                row.getString("clinical_outcome")
        );
    }

    public record LinkedChart(
            UUID patientId,

            Profile profile
    ) {
    }

    public record VisitSummary(
            Visit visit,

            String signedConclusion
    ) {
    }
}
