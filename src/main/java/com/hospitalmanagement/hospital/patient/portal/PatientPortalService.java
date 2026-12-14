package com.hospitalmanagement.hospital.patient.portal;

import com.hospitalmanagement.hospital.common.enums.UserRoles;
import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.encounter.service.EncounterAccess;
import com.hospitalmanagement.hospital.integration.user.client.UserServiceClient;
import com.hospitalmanagement.hospital.outpatient.OutpatientAuditRepository;
import com.hospitalmanagement.hospital.patient.portal.PatientPortalDtos.History;
import com.hospitalmanagement.hospital.patient.portal.PatientPortalDtos.Profile;
import com.hospitalmanagement.hospital.patient.portal.PatientPortalDtos.Summary;
import com.hospitalmanagement.hospital.patient.portal.PatientPortalRepository.LinkedChart;

import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional(isolation = Isolation.REPEATABLE_READ)
public class PatientPortalService {
    private final PatientPortalRepository patientPortalRepository;
    private final UserServiceClient userServiceClient;
    private final OutpatientAuditRepository outpatientAuditRepository;
    private final Clock clinicClock;

    public Profile profile(JwtAuthenticationToken authentication) {
        UUID actor = requirePatientAccount(authentication);
        LinkedChart chart = requireLinkedChart(actor);

        recordRead(
                actor,
                chart,
                "patients",
                chart.patientId(),
                "patient_portal_profile"
        );

        return chart.profile();
    }

    public History history(
            JwtAuthenticationToken authentication,
            int page,
            int size
    ) {
        UUID actor = requirePatientAccount(authentication);
        LinkedChart chart = requireLinkedChart(actor);

        if (page < 0 || size < 1 || size > 50) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        var visits = patientPortalRepository.findVisits(
                chart.patientId(),
                clinicClock.getZone().getId(),
                (long) page * size,
                size + 1
        );

        recordRead(
                actor,
                chart,
                "patients",
                chart.patientId(),
                "patient_portal_history"
        );

        boolean hasNext = visits.size() > size;

        return new History(
                List.copyOf(visits.subList(0, Math.min(size, visits.size()))),
                hasNext
        );
    }

    public Summary summary(
            JwtAuthenticationToken authentication,
            UUID visit
    ) {
        UUID actor = requirePatientAccount(authentication);
        LinkedChart chart = requireLinkedChart(actor);
        UUID patient = chart.patientId();

        var summary = patientPortalRepository.findSummary(
                patient,
                clinicClock.getZone().getId(),
                visit
        ).orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));

        var rooms = patientPortalRepository.findRooms(patient, visit);

        recordRead(
                actor,
                chart,
                "outpatient_visits",
                visit,
                "patient_portal_summary"
        );

        return new Summary(summary.visit(), rooms, summary.signedConclusion());
    }

    private UUID requirePatientAccount(JwtAuthenticationToken authentication) {
        UUID actor = EncounterAccess.actorId(authentication);
        EncounterAccess.requireRole(authentication, "ROLE_PATIENT");

        var account = userServiceClient.getAccountWithValidRole(actor);

        if (!account.isActivated() || account.role() != UserRoles.PATIENT.getValue()) {
            throw new BusinessException(ErrorCode.PATIENT_PORTAL_ACCESS_DENIED);
        }

        return actor;
    }

    private LinkedChart requireLinkedChart(UUID actor) {
        return patientPortalRepository.findChart(actor)
                .orElseThrow(() -> new BusinessException(ErrorCode.PATIENT_PORTAL_UNLINKED));
    }

    private void recordRead(
            UUID actor,
            LinkedChart chart,
            String entityType,
            UUID entityId,
            String purpose
    ) {
        outpatientAuditRepository.recordRead(
                actor,
                chart.patientId(),
                entityType,
                entityId,
                purpose
        );
    }
}
