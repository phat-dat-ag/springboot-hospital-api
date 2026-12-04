package com.hospitalmanagement.hospital.outpatient.ancillary;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.doctor.repository.DoctorRepository;
import com.hospitalmanagement.hospital.doctor.service.DoctorEligibility;
import com.hospitalmanagement.hospital.encounter.service.EncounterAccess;
import com.hospitalmanagement.hospital.outpatient.OutpatientVisitRepository;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryFinanceStore.PaidVisit;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryOrderStore.OrderState;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareDtos.RoomProgress;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareStore;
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
    private final EncounterAccess encounterAccess;
    private final RoomCareStore roomCareStore;
    private final OutpatientVisitRepository outpatientVisitRepository;
    private final DoctorRepository doctorRepository;
    private final DoctorEligibility doctorEligibility;
    private final PatientRepository patientRepository;
    private final AncillaryOrderStore ancillaryOrderStore;
    private final AncillaryFinanceStore ancillaryFinanceStore;
    private final Clock clinicClock;

    public UUID doctor(UUID actor, JwtAuthenticationToken authentication) {
        EncounterAccess.requireRole(authentication, "ROLE_DOCTOR");

        return encounterAccess.requireActiveDoctor(actor);
    }

    public RoomProgress assignedRoom(
            UUID encounter,
            UUID doctor,
            UUID actor, boolean write
    ) {
        var initial = roomCareStore.findPaidRoomProgress(encounter, false)
                .filter(item -> doctor.equals(item.doctorId()))
                .orElseThrow(() -> new BusinessException(ErrorCode.ENCOUNTER_NOT_FOUND));

        UUID visit = initial.ticket().visitId();
        lockPaid(visit, write);
        var current = roomCareStore.findPaidRoomProgress(encounter, write)
                .filter(item -> doctor.equals(item.doctorId()))
                .filter(item -> item.startedAt() != null)
                .orElseThrow(() -> new BusinessException(ErrorCode.ENCOUNTER_NOT_FOUND));

        if (write) {
            var profile = doctorRepository.findByIdForUpdate(doctor)
                    .filter(item -> actor.equals(item.getExternalUserId()))
                    .orElseThrow(() ->
                            new BusinessException(ErrorCode.ENCOUNTER_DOCTOR_UNAVAILABLE)
                    );

            doctorEligibility.requiresEligibleDoctorProfile(profile, LocalDate.now(clinicClock));
        }

        return current;
    }

    public OrderState scopedOrder(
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

    private PaidVisit lockPaid(UUID visit, boolean write) {
        outpatientVisitRepository.lockVisit(visit, write);
        PaidVisit paid = ancillaryFinanceStore.paidVisit(visit)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));

        if (write) {
            if (paid.finalized()) {
                throw new BusinessException(ErrorCode.ANCILLARY_ORDER_STATE);
            }

            patientRepository.findByIdForUpdate(paid.patientId())
                    .filter(patient -> patient.getDeletedAt() == null)
                    .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
        }

        return paid;
    }

    public boolean requireGrant(UUID service, UUID actor, boolean verify, boolean lock) {
        return ancillaryOrderStore.grant(service, actor, lock)
                .filter(canVerify -> !verify || canVerify)
                .orElseThrow(() -> new BusinessException(ErrorCode.OUTPATIENT_ACCESS_DENIED));
    }

    public OrderState requireOrder(UUID id) {
        return ancillaryOrderStore.find(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
    }
}
