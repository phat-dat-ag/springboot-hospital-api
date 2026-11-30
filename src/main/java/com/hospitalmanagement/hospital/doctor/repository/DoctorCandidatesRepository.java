package com.hospitalmanagement.hospital.doctor.repository;

import com.hospitalmanagement.hospital.doctor.dto.DoctorCandidate;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface DoctorCandidatesRepository {
    List<DoctorCandidate> findCandidatesByName(
            String doctorName,
            UUID cursorId,
            LocalDate asOfDate,
            int pageSize
    );
}
