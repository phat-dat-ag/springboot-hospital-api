package com.hospitalmanagement.hospital.security.jwt.internal;

import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

import java.io.IOException;

/**
 * Attaches a fresh Hospital identity token to each request through the User client.
 */
public final class ServiceTokenInterceptor implements ClientHttpRequestInterceptor {

    private final InternalJwtTokenService internalJwtTokenService;

    public ServiceTokenInterceptor(InternalJwtTokenService internalJwtTokenService) {
        this.internalJwtTokenService = internalJwtTokenService;
    }

    @Override
    public ClientHttpResponse intercept(
            HttpRequest request, byte[] body, ClientHttpRequestExecution execution
    ) throws IOException {
        request.getHeaders().setBearerAuth(internalJwtTokenService.generateToken().token());

        return execution.execute(request, body);
    }
}
