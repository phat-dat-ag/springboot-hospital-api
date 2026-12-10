package com.hospitalmanagement.hospital.encounter.entity;

import com.hospitalmanagement.hospital.common.entity.TimestampedEntity;
import com.hospitalmanagement.hospital.doctor.entity.Doctor;
import com.hospitalmanagement.hospital.encounter.enums.EncounterStatus;
import com.hospitalmanagement.hospital.encounter.service.EncounterTransitions;
import com.hospitalmanagement.hospital.patient.entity.Patient;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.experimental.FieldDefaults;
import lombok.experimental.FieldNameConstants;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "medical_encounters", schema = "public")
@FieldNameConstants(innerTypeName = "Fields", level = AccessLevel.PUBLIC)
@FieldDefaults(level = AccessLevel.PRIVATE)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MedicalEncounter extends TimestampedEntity {
    @Id
    @Column(name = "id", nullable = false, updatable = false)
    UUID id;

    @Column(name = "visit_id", nullable = false, insertable = false, updatable = false)
    UUID visitId;

    @Column(name = "room_id", insertable = false, updatable = false)
    UUID roomId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "patient_id", nullable = false, updatable = false)
    Patient patient;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "doctor_id", updatable = false)
    Doctor doctor;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    EncounterStatus status;

    @Column(name = "started_at")
    Instant startedAt;

    @Column(name = "ended_at")
    Instant endedAt;

    @Column(name = "cancellation_reason")
    String cancellationReason;

    @Column(name = "clinical_conclusion", length = 4000)
    String clinicalConclusion;

    @Column(
            name = "conclusion_template_code",
            length = 40,
            insertable = false,
            updatable = false
    )
    String conclusionTemplateCode;

    @Column(
            name = "conclusion_template_text",
            length = 4000,
            insertable = false,
            updatable = false
    )
    String conclusionTemplateText;

    public void changeStatus(
            EncounterStatus target,
            String reason,
            Instant instant
    ) {
        if (!EncounterTransitions.allows(status, target)) {
            throw new IllegalArgumentException("Unsupported encounter transition");
        }

        status = target;

        if (target == EncounterStatus.IN_PROGRESS) {
            startedAt = instant;
        }

        if (target == EncounterStatus.COMPLETED) {
            endedAt = instant;
        }

        if (target == EncounterStatus.CANCELLED) {
            cancellationReason = reason;
        }
    }
}

