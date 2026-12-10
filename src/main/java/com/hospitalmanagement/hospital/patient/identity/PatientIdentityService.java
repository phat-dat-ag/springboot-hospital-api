package com.hospitalmanagement.hospital.patient.identity;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.outpatient.OutpatientAuditRepository;
import com.hospitalmanagement.hospital.outpatient.intake.ReceptionService;
import com.hospitalmanagement.hospital.patient.dto.request.RegisterPatientRequest;
import com.hospitalmanagement.hospital.patient.dto.response.PatientDemographicsResponse;
import com.hospitalmanagement.hospital.patient.dto.response.PatientRegistrationResponse;
import com.hospitalmanagement.hospital.patient.identity.PatientIdentityDtos.Identifiers;
import com.hospitalmanagement.hospital.patient.identity.PatientIdentityDtos.Lookup;
import com.hospitalmanagement.hospital.patient.identity.PatientIdentityDtos.Register;
import com.hospitalmanagement.hospital.patient.service.PatientDemographicsService;
import com.hospitalmanagement.hospital.patient.service.PatientService;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class PatientIdentityService {
    private final PatientIdentityStore patientIdentityStore;
    private final PatientDemographicsService patientDemographicsService;
    private final PatientService patientService;
    private final ReceptionService receptionService;
    private final OutpatientAuditRepository outpatientAuditRepository;

    @Transactional
    public PatientDemographicsResponse lookup(
            UUID ticketId,
            Lookup request,
            UUID actor
    ) {
        receptionService.requireServingClaim(ticketId, actor);
        validateIdentifier(request.value());

        UUID patient = patientIdentityStore.findActivePatient(request);

        return patientDemographicsService.getDemographics(patient, actor.toString());
    }

    @Transactional
    public PatientRegistrationResponse register(
            UUID ticketId,
            Register request,
            UUID actor
    ) {
        receptionService.requireServingClaim(ticketId, actor);

        var registration = new RegisterPatientRequest(
                "MRN-" + UUID.randomUUID(),
                request.givenName(),
                request.familyName(),
                request.dateOfBirth(),
                request.sexAtBirth(),
                request.contacts()
        );

        var patient = patientService.registerPatient(
                registration,
                actor.toString()
        );

        if (request.identifiers() != null) {
            writeIdentifiers(patient.id(), request.identifiers(), actor);
        }

        return patient;
    }

    @Transactional
    public void update(
            UUID patientId,
            Identifiers identifiers,
            UUID actor
    ) {
        writeIdentifiers(patientId, identifiers, actor);
    }

    private void writeIdentifiers(
            UUID patientId,
            Identifiers identifiers,
            UUID actor
    ) {
        if (identifiers.cccd() == null && identifiers.bhyt() == null) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        validateIdentifier(identifiers.cccd());
        validateIdentifier(identifiers.bhyt());

        patientIdentityStore.updateIdentifiers(patientId, identifiers);
        outpatientAuditRepository.recordUpdate(
                actor,
                patientId,
                "patients",
                patientId,
                "patient_identifiers_updated"
        );
    }

    private static void validateIdentifier(String value) {
        if (value != null && (value.isBlank() || value.indexOf(0) >= 0)) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
    }
}
