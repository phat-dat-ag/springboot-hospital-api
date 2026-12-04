package com.hospitalmanagement.hospital.integration.user.controller;

import com.hospitalmanagement.hospital.config.OpenApiConfig;
import com.hospitalmanagement.hospital.integration.user.dto.UserIntegrationResponse;
import com.hospitalmanagement.hospital.integration.user.service.UserIntegrationService;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/hospital/technical")
@RequiredArgsConstructor
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class UserIntegrationController {

    private final UserIntegrationService userIntegrationService;

    @GetMapping("/users/{id}")
    public UserIntegrationResponse getUser(@PathVariable UUID id) {
        return userIntegrationService.getUser(id);
    }
}
