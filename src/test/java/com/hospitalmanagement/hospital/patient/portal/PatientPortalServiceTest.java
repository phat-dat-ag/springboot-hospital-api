package com.hospitalmanagement.hospital.patient.portal;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.integration.user.client.UserServiceClient;
import com.hospitalmanagement.hospital.integration.user.client.UserServiceClient.AccountIdentity;
import com.hospitalmanagement.hospital.outpatient.OutpatientAuditRepository;
import com.hospitalmanagement.hospital.patient.portal.PatientPortalDtos.Profile;
import com.hospitalmanagement.hospital.patient.portal.PatientPortalDtos.Visit;
import com.hospitalmanagement.hospital.patient.portal.PatientPortalRepository.LinkedChart;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

public class PatientPortalServiceTest {
    private static final UUID ACTOR = UUID.randomUUID();
    private static final UUID PATIENT = UUID.randomUUID();
    private static final UUID VISIT = UUID.randomUUID();
    private static final LocalDate VISIT_DATE = LocalDate.of(2026, 1, 10);

    private final PatientPortalRepository patientPortalRepository =
            mock(PatientPortalRepository.class);
    private final UserServiceClient userServiceClient = mock(UserServiceClient.class);
    private final OutpatientAuditRepository outpatientAuditRepository =
            mock(OutpatientAuditRepository.class);
    private final PatientPortalService patientPortalService = new PatientPortalService(
            patientPortalRepository,
            userServiceClient,
            outpatientAuditRepository,
            Clock.systemUTC()
    );

    @Test
    public void checksCurrentActivationBeforeLookingUpAnyChart() {
        given(userServiceClient.getAccountWithValidRole(ACTOR))
                .willReturn(new AccountIdentity(ACTOR, false, 2));

        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> patientPortalService.profile(patientToken()))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(ErrorCode.PATIENT_PORTAL_ACCESS_DENIED);

        verifyNoInteractions(patientPortalRepository, outpatientAuditRepository);
    }

    @Test
    public void checksCurrentRoleEvenWithAnIssuedPatientToken() {
        given(userServiceClient.getAccountWithValidRole(ACTOR))
                .willReturn(new AccountIdentity(ACTOR, true, 3));

        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> patientPortalService.summary(patientToken(), VISIT))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(ErrorCode.PATIENT_PORTAL_ACCESS_DENIED);

        verifyNoInteractions(patientPortalRepository, outpatientAuditRepository);
    }

    @Test
    public void deniesAnAccountWithoutAnActiveChartLink() {
        given(userServiceClient.getAccountWithValidRole(ACTOR))
                .willReturn(new AccountIdentity(ACTOR, true, 2));
        given(patientPortalRepository.findChart(ACTOR)).willReturn(Optional.empty());

        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> patientPortalService.history(patientToken(), 0, 10))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(ErrorCode.PATIENT_PORTAL_UNLINKED);

        verify(patientPortalRepository).findChart(ACTOR);
        verifyNoMoreInteractions(patientPortalRepository);
        verifyNoInteractions(outpatientAuditRepository);
    }

    @Test
    public void missingScopedSummaryDoesNotReadRoomsOrAuditADisclosure() {
        givenLinkedAccount();
        given(patientPortalRepository.findSummary(PATIENT, "Z", VISIT))
                .willReturn(Optional.empty());

        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> patientPortalService.summary(patientToken(), VISIT))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);

        verify(patientPortalRepository).findChart(ACTOR);
        verify(patientPortalRepository).findSummary(PATIENT, "Z", VISIT);
        verifyNoMoreInteractions(patientPortalRepository);
        verifyNoInteractions(outpatientAuditRepository);
    }

    @Test
    public void historyLimitsResultsBeforeDisclosureAndAuditsTheLinkedChart() {
        givenLinkedAccount();
        Visit visit = new Visit(VISIT, VISIT_DATE, "finalized", "incomplete_care");
        Visit extra = new Visit(UUID.randomUUID(), VISIT_DATE, "open", null);
        given(patientPortalRepository.findVisits(PATIENT, "Z", 2, 3))
                .willReturn(List.of(visit, extra, extra));

        var history = patientPortalService.history(patientToken(), 1, 2);

        assertThat(history.hasNext()).isTrue();
        assertThat(history.items()).containsExactly(visit, extra);
        verify(outpatientAuditRepository)
                .recordRead(ACTOR, PATIENT, "patients", PATIENT, "patient_portal_history");
    }

    private void givenLinkedAccount() {
        given(userServiceClient.getAccountWithValidRole(ACTOR))
                .willReturn(new AccountIdentity(ACTOR, true, 2));

        Profile profile = new Profile(null, "Synthetic", null, null);
        given(patientPortalRepository.findChart(ACTOR))
                .willReturn(Optional.of(new LinkedChart(PATIENT, profile)));
    }

    private static JwtAuthenticationToken patientToken() {
        Jwt jwt = Jwt.withTokenValue("synthetic")
                .header("alg", "RS256")
                .subject(ACTOR.toString())
                .build();

        return new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_PATIENT")));
    }
}
