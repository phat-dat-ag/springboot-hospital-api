package com.hospitalmanagement.hospital.outpatient.access;

import com.hospitalmanagement.hospital.common.enums.UserRoles;
import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.doctor.service.DoctorEligibility;
import com.hospitalmanagement.hospital.encounter.service.EncounterAccess;
import com.hospitalmanagement.hospital.integration.user.client.UserServiceClient;
import com.hospitalmanagement.hospital.outpatient.OutpatientAuditRepository;
import com.hospitalmanagement.hospital.outpatient.OutpatientRequestLocks;
import com.hospitalmanagement.hospital.outpatient.access.AdminAccessDtos.Access;
import com.hospitalmanagement.hospital.outpatient.access.AdminAccessDtos.Assignment;
import com.hospitalmanagement.hospital.outpatient.access.AdminAccessDtos.AssignmentKind;
import com.hospitalmanagement.hospital.outpatient.access.AdminAccessDtos.Grant;
import com.hospitalmanagement.hospital.outpatient.access.AdminAccessDtos.OptionKind;
import com.hospitalmanagement.hospital.outpatient.access.AdminAccessDtos.Options;
import com.hospitalmanagement.hospital.outpatient.access.AdminAccessDtos.Scope;

import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AdminAccessService {
    private static final int OPTION_PAGE_SIZE = 50;

    private final AdminAccessStore adminAccessStore;
    private final UserServiceClient userServiceClient;
    private final DoctorEligibility doctorEligibility;
    private final OutpatientRequestLocks outpatientRequestLocks;
    private final OutpatientAuditRepository outpatientAuditRepository;
    private final Clock clinicClock;

    @Transactional(readOnly = true)
    public Access access(UUID accountId, JwtAuthenticationToken authentication) {
        administrator(authentication);

        return currentAccess(accountId);
    }

    @Transactional(readOnly = true)
    public Options options(OptionKind kind, UUID after, JwtAuthenticationToken authentication) {
        administrator(authentication);

        var options = adminAccessStore.options(kind, after, LocalDate.now(clinicClock));

        if (options.size() <= OPTION_PAGE_SIZE) {
            return new Options(options, null);
        }

        var page = options.subList(0, OPTION_PAGE_SIZE);

        return new Options(page, page.get(page.size() - 1).id());
    }

    @Transactional
    public Access grant(UUID accountId, Grant grant, JwtAuthenticationToken authentication) {
        UUID actor = administrator(authentication);
        boolean scoped = grant.kind() == AssignmentKind.ROOM
                || grant.kind() == AssignmentKind.ANCILLARY;
        boolean ancillary = grant.kind() == AssignmentKind.ANCILLARY;

        if (scoped != (grant.scopeId() != null)
                || (!ancillary && (grant.canVerify() || grant.expectedAssignmentId() != null))
        ) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        lockAccount(accountId);
        var account = userServiceClient.getAccountWithValidRole(accountId);

        if (!account.isActivated() || account.role() != UserRoles.STAFF.getValue()) {
            throw new BusinessException(ErrorCode.ADMIN_ACCOUNT_INELIGIBLE);
        }

        if (scoped && !adminAccessStore.activeScope(grant.kind(), grant.scopeId())) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }

        Assignment previous = adminAccessStore.assignments(accountId).stream()
                .filter(item -> item.kind() == grant.kind())
                .filter(item -> Objects.equals(
                        item.scope() == null ? null : item.scope().id(), grant.scopeId()
                ))
                .findFirst()
                .orElse(null);

        UUID currentId = previous == null ? null : previous.id();

        if (!Objects.equals(currentId, grant.expectedAssignmentId())) {
            throw new BusinessException(ErrorCode.ADMIN_ACCESS_CONFLICT);
        }

        if (previous != null) {
            end(actor, accountId, previous);
        }

        UUID id = adminAccessStore.grant(actor, accountId, grant);
        outpatientAuditRepository.recordCreation(
                actor, null, "staff_assignment", id, "operational_access_granted"
        );

        return currentAccess(accountId);
    }

    @Transactional
    public Access revoke(UUID accountId, UUID assignmentId, JwtAuthenticationToken authentication) {
        UUID actor = administrator(authentication);
        lockAccount(accountId);

        Assignment assignment = adminAccessStore.assignments(accountId).stream()
                .filter(item -> item.id().equals(assignmentId))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));

        end(actor, accountId, assignment);

        return currentAccess(accountId);
    }

    @Transactional
    public Access linkDoctor(UUID accountId, UUID doctorId, JwtAuthenticationToken authentication) {
        UUID actor = administrator(authentication);
        lockAccount(accountId);
        doctorEligibility.requiresEligibleDoctorAccount(accountId);

        LocalDate today = LocalDate.now(clinicClock);
        var linked = adminAccessStore.doctorProfile(accountId, today);

        if (linked.isPresent() || !adminAccessStore.linkDoctor(accountId, doctorId, today)) {
            throw new BusinessException(ErrorCode.ADMIN_ACCESS_CONFLICT);
        }

        outpatientAuditRepository.recordUpdate(
                actor, null, "doctors", doctorId, "doctor_account_linked"
        );

        return currentAccess(accountId);
    }

    private void end(UUID actor, UUID accountId, Assignment assignment) {
        if (!adminAccessStore.end(actor, accountId, assignment)) {
            throw new BusinessException(ErrorCode.ADMIN_ACCESS_CONFLICT);
        }

        outpatientAuditRepository.recordUpdate(
                actor, null, "staff_assignment", assignment.id(), "operational_access_revoked"
        );
    }

    private UUID administrator(JwtAuthenticationToken authentication) {
        EncounterAccess.requireRole(authentication, "ROLE_ADMIN");
        UUID actor = EncounterAccess.actorId(authentication);
        var account = userServiceClient.getAccountWithValidRole(actor);

        if (!account.isActivated() || account.role() != UserRoles.ADMIN.getValue()) {
            throw new BusinessException(ErrorCode.OUTPATIENT_ACCESS_DENIED);
        }

        return actor;
    }

    private void lockAccount(UUID accountId) {
        outpatientRequestLocks.lockRequest("admin-account-access", accountId.toString());
    }

    private Access currentAccess(UUID accountId) {
        Scope profile = adminAccessStore.doctorProfile(accountId, LocalDate.now(clinicClock))
                .orElse(null);

        return new Access(adminAccessStore.assignments(accountId), profile);
    }
}
