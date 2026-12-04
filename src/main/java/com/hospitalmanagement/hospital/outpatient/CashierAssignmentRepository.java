package com.hospitalmanagement.hospital.outpatient;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class CashierAssignmentRepository {
    private final JdbcClient jdbc;

    public boolean isCashier(UUID actor, boolean lock) {
        String lockingClause = lock ? " FOR SHARE" : "";

        return jdbc.sql("""
                        SELECT id FROM outpatient_cashier_assignments
                        WHERE staff_user_id = :actor AND ended_at IS NULL
                        """ + lockingClause)
                .param("actor", actor)
                .query(UUID.class)
                .optional()
                .isPresent();
    }
}
