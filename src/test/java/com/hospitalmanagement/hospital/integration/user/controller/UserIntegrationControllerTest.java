package com.hospitalmanagement.hospital.integration.user.controller;

import com.hospitalmanagement.hospital.common.enums.UserRoles;
import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.common.exception.UnreadableRequestDetails;
import com.hospitalmanagement.hospital.security.config.UserSecurityConfig;
import com.hospitalmanagement.hospital.integration.user.dto.UserIntegrationDTO;
import com.hospitalmanagement.hospital.integration.user.dto.UserIntegrationResponse;
import com.hospitalmanagement.hospital.security.jwt.user.JwtRoleConverter;
import com.hospitalmanagement.hospital.integration.user.service.impl.UserIntegrationServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.core.authority.AuthorityUtils.createAuthorityList;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(UserIntegrationController.class)
@Import({UserSecurityConfig.class, JwtRoleConverter.class, UnreadableRequestDetails.class})
class UserIntegrationControllerTest {
    private static final UUID ID = UUID.fromString("f05bf709-5cb8-4a4c-9ac4-e537b5579aef");
    private static final String PATH = "/api/v1/hospital/technical/users/" + ID;

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private UserIntegrationServiceImpl userIntegrationServiceImpl;

    @MockitoBean
    private JwtDecoder decoder;

    @Test
    void retainsExistingAuthenticationAndRoleRules() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        mvc.perform(get(PATH).with(jwt().authorities(createAuthorityList("ROLE_OTHER"))))
                .andExpect(status().isForbidden());

        verifyNoInteractions(userIntegrationServiceImpl);
    }

    @Test
    void returnsUnwrappedUserForAuthenticatedCaller() throws Exception {
        given(userIntegrationServiceImpl.getUser(ID)).willReturn(new UserIntegrationResponse(new UserIntegrationDTO(
                ID,
                "test-user",
                UserRoles.USER.getValue(),
                "test@example.invalid",
                true,
                LocalDateTime.of(2026, 11, 1, 10, 0),
                null
        )));

        mvc.perform(get(PATH).with(jwt().authorities(createAuthorityList("ROLE_USER"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.id").value(ID.toString()))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    void upstreamFailuresRetainGeneric500Envelope() throws Exception {
        given(userIntegrationServiceImpl.getUser(ID)).willThrow(new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR));

        mvc.perform(get(PATH).with(jwt().authorities(createAuthorityList("ROLE_ADMIN"))))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("INTERNAL_SERVER_ERROR"))
                .andExpect(jsonPath("$.message").value("An unexpected error occurred"));
    }
}
