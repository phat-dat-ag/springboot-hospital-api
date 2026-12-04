package com.hospitalmanagement.hospital.doctor.repository;

import com.hospitalmanagement.hospital.doctor.entity.Doctor;

import lombok.NonNull;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

import java.util.Optional;
import java.util.UUID;

public interface DoctorRepository
        extends DoctorCandidatesRepository,
        JpaRepository<@NonNull Doctor, @NonNull UUID> {

    @Query(
            "select d.id " +
                    "from Doctor d " +
                    "where d.externalUserId = :account and d.deletedAt is null"
    )
    Optional<UUID> findActiveIdByAccount(@Param("account") UUID account);

    @Query("""
            select d.externalUserId from Doctor d
            where d.id = :id and d.deletedAt is null and d.externalUserId is not null
            """)
    Optional<UUID> findActiveAccountById(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select doctor from Doctor doctor where doctor.id = :id")
    Optional<Doctor> findByIdForUpdate(@Param("id") UUID id);
}

