package com.hospitalmanagement.hospital.doctor.entity;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.experimental.FieldNameConstants;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Read subset used by the encounter workflow; no doctor-management writes.
 */
@Entity
@Table(name = "doctors", schema = "public")
@FieldNameConstants(innerTypeName = "Fields", level = AccessLevel.PUBLIC)
@FieldDefaults(level = AccessLevel.PRIVATE)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Doctor {
    @Id
    @Column(name = "id", nullable = false, updatable = false)
    UUID id;

    @Column(name = "external_user_id")
    UUID externalUserId;

    @Column(name = "license_expires_on")
    LocalDate licenseExpiresOn;

    @Column(name = "deleted_at")
    Instant deletedAt;
}

