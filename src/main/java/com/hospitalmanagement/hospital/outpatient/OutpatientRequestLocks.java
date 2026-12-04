package com.hospitalmanagement.hospital.outpatient;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class OutpatientRequestLocks {
    private final JdbcClient jdbc;

    public void lockRequest(String scope, String key) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext(:scope), hashtext(:key))")
                .param("scope", scope)
                .param("key", key)
                .query((row, index) -> true)
                .single();
    }
}
