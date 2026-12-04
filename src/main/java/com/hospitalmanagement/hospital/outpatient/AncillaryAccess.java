package com.hospitalmanagement.hospital.outpatient;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.doctor.repository.DoctorRepository;
import com.hospitalmanagement.hospital.doctor.service.DoctorEligibility;
import com.hospitalmanagement.hospital.encounter.service.EncounterAccess;
import com.hospitalmanagement.hospital.outpatient.AncillaryFinanceStore.PaidVisit;
import com.hospitalmanagement.hospital.outpatient.AncillaryOrderStore.OrderState;
import com.hospitalmanagement.hospital.outpatient.RoomCareStore.RoomState;
import com.hospitalmanagement.hospital.patient.repository.PatientRepository;

import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;

@Service
@RequiredArgsConstructor
class AncillaryAccess {
    private final EncounterAccess access;
    private final RoomCareStore rooms;
    private final DoctorRepository doctors;
    private final DoctorEligibility eligibility;
    private final PatientRepository patients;
    private final AncillaryOrderStore orders;
    private final AncillaryFinanceStore finance;
    private final Clock clinicClock;

    UUID doctor(UUID actor, JwtAuthenticationToken authentication) {
        EncounterAccess.requireRole(authentication, "ROLE_DOCTOR");

        return access.requireActiveDoctor(actor);
    }

    RoomState assignedRoom(
            UUID encounter,
            UUID doctor,
            UUID actor, boolean write
    ) {
        var initial = rooms.findEncounter(encounter, false)
                .filter(item -> doctor.equals(item.progress().doctorId()))
                .orElseThrow(() -> new BusinessException(ErrorCode.ENCOUNTER_NOT_FOUND));

        UUID visit = initial.progress().ticket().visitId();
        lockPaid(visit, write);
        var current = rooms.findEncounter(encounter, write)
                .filter(item -> doctor.equals(item.progress().doctorId()))
                .filter(item -> item.progress().startedAt() != null)
                .orElseThrow(() -> new BusinessException(ErrorCode.ENCOUNTER_NOT_FOUND));

        if (write) {
            var profile = doctors.findByIdForUpdate(doctor)
                    .filter(item -> actor.equals(item.getExternalUserId()))
                    .orElseThrow(() ->
                            new BusinessException(ErrorCode.ENCOUNTER_DOCTOR_UNAVAILABLE)
                    );

            eligibility.requiresEligibleDoctorProfile(profile, LocalDate.now(clinicClock));
        }

        return current;
    }

    OrderState scopedOrder(
            UUID order,
            UUID service,
            UUID actor,
            boolean write,
            boolean verify
    ) {
        var initial = requireOrder(order);

        UUID scope = initial.order().service().id();

        if (service != null && !scope.equals(service)) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }

        requireGrant(scope, actor, verify, false);
        lockPaid(initial.order().visitId(), write);

        requireGrant(scope, actor, verify, true);

        return requireOrder(order);
    }

    PaidVisit lockPaid(UUID visit, boolean write) {
        rooms.lockVisit(visit, write);
        PaidVisit paid = finance.paidVisit(visit)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));

        if (write) {
            if (paid.finalized()) {
                throw new BusinessException(ErrorCode.ANCILLARY_ORDER_STATE);
            }

            patients.findByIdForUpdate(paid.patientId())
                    .filter(patient -> patient.getDeletedAt() == null)
                    .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
        }

        return paid;
    }

    boolean requireGrant(UUID service, UUID actor, boolean verify, boolean lock) {
        return orders.grant(service, actor, lock)
                .filter(canVerify -> !verify || canVerify)
                .orElseThrow(() -> new BusinessException(ErrorCode.OUTPATIENT_ACCESS_DENIED));
    }

    OrderState requireOrder(UUID id) {
        return orders.find(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
    }
}
