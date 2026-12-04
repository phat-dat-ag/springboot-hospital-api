package com.hospitalmanagement.hospital.integration.user.client;

import com.hospitalmanagement.hospital.common.enums.UserRoles;
import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.integration.config.ServiceEndpointProperties;
import com.hospitalmanagement.hospital.integration.user.dto.UserIntegrationDTO;
import com.hospitalmanagement.hospital.integration.user.dto.UserIntegrationResponse;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

import java.time.LocalDateTime;
import java.util.UUID;

@Component
@Slf4j
public class UserServiceClient {

    private final RestClient restClient;
    private final ServiceEndpointProperties properties;

    public UserServiceClient(
            @Qualifier("userRestClient")
            RestClient restClient,

            ServiceEndpointProperties properties
    ) {
        this.restClient = restClient;
        this.properties = properties;
    }

    public UserIntegrationResponse getUser(UUID userId) {
        UserAccount user = lookupUser(userId);

        return new UserIntegrationResponse(new UserIntegrationDTO(
                user.id(),
                user.username(),
                user.role.intValue(),
                user.email(),
                user.isActivated() != null
                        && user.isActivated().asBoolean(false),
                user.createdAt(),
                user.updatedAt()
        ));
    }

    public AccountIdentity getAccountWithValidRole(UUID userId) {
        UserAccount user = lookupUser(userId);
        JsonNode role = user.role();

        if (role == null
                || !role.isIntegralNumber()
                || !role.canConvertToInt()
                || !UserRoles.ROLE_VALUES.contains(role.intValue())
                || user.isActivated() == null
                || !user.isActivated().isBoolean()
        ) {
            log.atInfo()
                    .addKeyValue("event", "dependency.user.invalid_identity")
                    .addKeyValue("stage", "dependency")
                    .addKeyValue("operation", "getAccountWithValidRole")
                    .log("User Service returned incomplete or invalid account identity");

            throw new BusinessException(ErrorCode.USER_INVALID_ROLE);
        }

        return new AccountIdentity(
                user.id(),
                user.isActivated().asBoolean(),
                role.intValue()
        );
    }

    private UserAccount lookupUser(UUID userId) {
        UserLookupResponse response;

        try {
            response = restClient
                    .get()
                    .uri(properties.getUser().getUser() + "/{id}", userId)
                    .retrieve()
                    .body(UserLookupResponse.class);
        } catch (RestClientResponseException | ResourceAccessException failure) {
            throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
        } catch (RestClientException failure) {
            invalidResponse("response_decode_failed", failure.getClass().getSimpleName());
            throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
        }

        if (response == null
                || response.user() == null
                || !userId.equals(response.user().id())
        ) {
            invalidResponse("identity_mismatch_or_missing", null);

            throw new BusinessException(ErrorCode.USER_INVALID_RESPONSE);
        }

        return response.user();
    }

    private static void invalidResponse(String outcome, String type) {
        var event = log.atInfo()
                .addKeyValue("event", "dependency.user.invalid_response")
                .addKeyValue("stage", "dependency")
                .addKeyValue("operation", "lookupAccount")
                .addKeyValue("outcome", outcome);
        if (type != null) {
            event.addKeyValue("upstream.errorType", type);
        }
        event.log("User Service response could not be used");
    }

    public record AccountIdentity(
            UUID id,

            boolean isActivated,

            int role
    ) {
    }

    private record UserLookupResponse(
            UserAccount user
    ) {
    }

    private record UserAccount(
            UUID id,

            String username,

            String email,

            JsonNode isActivated,

            LocalDateTime createdAt,

            LocalDateTime updatedAt,

            JsonNode role
    ) {
    }
}
