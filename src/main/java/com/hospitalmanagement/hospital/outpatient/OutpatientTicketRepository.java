package com.hospitalmanagement.hospital.outpatient;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class OutpatientTicketRepository {
    private final JdbcClient jdbc;

    public void transition(UUID id, String status, UUID actor, String reason) {
        jdbc.sql("""
                        UPDATE outpatient_tickets
                        SET status = :status, changed_by_user_id = :actor, reason = :reason
                        WHERE id = :id
                        """)
                .param("status", status)
                .param("actor", actor)
                .param("reason", reason)
                .param("id", id)
                .update();
    }
}
