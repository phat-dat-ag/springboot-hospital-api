package com.hospitalmanagement.hospital.outpatient.access;

import com.hospitalmanagement.hospital.outpatient.access.AdminAccessDtos.Assignment;
import com.hospitalmanagement.hospital.outpatient.access.AdminAccessDtos.AssignmentKind;
import com.hospitalmanagement.hospital.outpatient.access.AdminAccessDtos.Grant;
import com.hospitalmanagement.hospital.outpatient.access.AdminAccessDtos.OptionKind;
import com.hospitalmanagement.hospital.outpatient.access.AdminAccessDtos.Scope;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class AdminAccessStore {
    private static final String DOCTOR_SCOPE = """
            SELECT id, license_number AS code, concat_ws(' ', family_name, given_name) AS name,
                deleted_at IS NULL AND coalesce(license_expires_on >= :today, true) AS active
            FROM doctors
            """;

    private final JdbcClient jdbcClient;

    public List<Assignment> assignments(UUID accountId) {
        return jdbcClient.sql("""
                        SELECT a.id, 'ROOM' AS kind, r.id AS scope_id, r.code, r.name,
                            r.is_active AS active, false AS can_verify
                        FROM outpatient_room_operator_assignments a
                        JOIN outpatient_rooms r ON r.id = a.room_id
                        WHERE a.staff_user_id = :account AND a.ended_at IS NULL
                        UNION ALL
                        SELECT id, 'CASHIER', NULL, NULL, NULL, true, false
                        FROM outpatient_cashier_assignments
                        WHERE staff_user_id = :account AND ended_at IS NULL
                        UNION ALL
                        SELECT id, 'PHARMACY', NULL, NULL, NULL, true, false
                        FROM pharmacy_staff_assignments
                        WHERE staff_user_id = :account AND ended_at IS NULL
                        UNION ALL
                        SELECT a.id, 'ANCILLARY', s.id, s.code, s.name, s.is_active, a.can_verify
                        FROM ancillary_staff_assignments a
                        JOIN ancillary_services s ON s.id = a.service_id
                        WHERE a.staff_user_id = :account AND a.ended_at IS NULL
                        ORDER BY kind, code, id
                        """)
                .param("account", accountId)
                .query((row, index) -> {
                    UUID scopeId = row.getObject("scope_id", UUID.class);
                    Scope scope = scopeId == null ? null : new Scope(
                            scopeId, row.getString("code"), row.getString("name"),
                            row.getBoolean("active")
                    );

                    return new Assignment(
                            row.getObject("id", UUID.class),
                            AssignmentKind.valueOf(row.getString("kind")),
                            scope,
                            row.getBoolean("can_verify")
                    );
                })
                .list();
    }

    public Optional<Scope> doctorProfile(UUID accountId, LocalDate today) {
        return jdbcClient.sql(DOCTOR_SCOPE + " WHERE external_user_id = :account")
                .param("today", today)
                .param("account", accountId)
                .query(Scope.class)
                .optional();
    }

    public List<Scope> options(OptionKind kind, UUID after, LocalDate today) {
        String selection = switch (kind) {
            case ROOM -> """
                    SELECT id, code, name, is_active AS active
                    FROM outpatient_rooms WHERE is_active
                    """;
            case ANCILLARY -> """
                    SELECT id, code, name, is_active AS active
                    FROM ancillary_services WHERE is_active
                    """;
            case DOCTOR -> DOCTOR_SCOPE + """
                    WHERE external_user_id IS NULL AND deleted_at IS NULL
                      AND coalesce(license_expires_on >= :today, true)
                    """;
        };

        JdbcClient.StatementSpec query = jdbcClient.sql(selection + """
                        AND (CAST(:after AS uuid) IS NULL OR id > :after)
                        ORDER BY id LIMIT 51
                        """)
                .param("after", after);

        if (kind == OptionKind.DOCTOR) {
            query.param("today", today);
        }

        return query.query(Scope.class).list();
    }

    public boolean activeScope(AssignmentKind kind, UUID scopeId) {
        String table = kind == AssignmentKind.ROOM ? "outpatient_rooms" : "ancillary_services";

        return jdbcClient.sql("SELECT id FROM " + table + " WHERE id = :id AND is_active FOR SHARE")
                .param("id", scopeId)
                .query(UUID.class)
                .optional()
                .isPresent();
    }

    public UUID grant(UUID actor, UUID accountId, Grant grant) {
        String scope = switch (grant.kind()) {
            case ROOM -> ", room_id";
            case ANCILLARY -> ", service_id, can_verify";
            default -> "";
        };
        String bindings = switch (grant.kind()) {
            case ROOM -> ", :scope";
            case ANCILLARY -> ", :scope, :verify";
            default -> "";
        };

        JdbcClient.StatementSpec insert = jdbcClient.sql(
                        ("INSERT INTO %s (staff_user_id, assigned_by_user_id%s)"
                                + " VALUES (:account, :actor%s) RETURNING id")
                                .formatted(table(grant.kind()), scope, bindings)
                )
                .param("account", accountId)
                .param("actor", actor);

        if (grant.scopeId() != null) {
            insert.param("scope", grant.scopeId());
        }

        if (grant.kind() == AssignmentKind.ANCILLARY) {
            insert.param("verify", grant.canVerify());
        }

        return insert.query(UUID.class).single();
    }

    public boolean end(UUID actor, UUID accountId, Assignment assignment) {
        return jdbcClient.sql("""
                        UPDATE %s SET ended_at = clock_timestamp(), ended_by_user_id = :actor
                        WHERE id = :id AND staff_user_id = :account AND ended_at IS NULL
                        """.formatted(table(assignment.kind())))
                .param("actor", actor)
                .param("id", assignment.id())
                .param("account", accountId)
                .update() == 1;
    }

    public boolean linkDoctor(UUID accountId, UUID doctorId, LocalDate today) {
        return jdbcClient.sql("""
                        UPDATE doctors SET external_user_id = :account, updated_at = clock_timestamp()
                        WHERE id = :doctor AND external_user_id IS NULL AND deleted_at IS NULL
                          AND coalesce(license_expires_on >= :today, true)
                        """)
                .param("doctor", doctorId)
                .param("account", accountId)
                .param("today", today)
                .update() == 1;
    }

    private String table(AssignmentKind kind) {
        return switch (kind) {
            case ROOM -> "outpatient_room_operator_assignments";
            case CASHIER -> "outpatient_cashier_assignments";
            case PHARMACY -> "pharmacy_staff_assignments";
            case ANCILLARY -> "ancillary_staff_assignments";
        };
    }
}
