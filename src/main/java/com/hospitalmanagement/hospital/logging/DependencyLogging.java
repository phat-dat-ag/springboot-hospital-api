package com.hospitalmanagement.hospital.logging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

import java.io.IOException;

public record DependencyLogging(
        String dependency,

        String operation
) implements ClientHttpRequestInterceptor {
    private static final Logger LOG = LoggerFactory.getLogger(DependencyLogging.class);

    @Override
    public ClientHttpResponse intercept(
            HttpRequest request,
            byte[] body,
            ClientHttpRequestExecution execution
    ) throws IOException {
        long started = System.nanoTime();
        ClientHttpResponse result;

        try {
            result = execution.execute(request, body);
        } catch (IOException | RuntimeException failure) {
            LOG.atInfo()
                    .addKeyValue("event", "hospital.dependency.completed")
                    .addKeyValue("stage", "dependency")
                    .addKeyValue("dependency", dependency)
                    .addKeyValue("operation", operation)
                    .addKeyValue("durationMs", elapsedMillis(started))
                    .addKeyValue("outcome", "call_failed")
                    .addKeyValue("upstream.errorType", failure.getClass().getSimpleName())
                    .log("Dependency call failed");
            throw failure;
        }

        var event = LOG.atInfo()
                .addKeyValue("event", "hospital.dependency.completed")
                .addKeyValue("stage", "dependency")
                .addKeyValue("dependency", dependency)
                .addKeyValue("operation", operation)
                .addKeyValue("durationMs", elapsedMillis(started));

        try {
            int status = result.getStatusCode().value();
            event.addKeyValue("upstream.status", status)
                    .addKeyValue("outcome", status >= 400 ? "upstream_rejected" : "response_received");
        } catch (IOException | IllegalArgumentException unavailable) {
            event.addKeyValue("outcome", "status_unavailable")
                    .addKeyValue("upstream.errorType", unavailable.getClass().getSimpleName());
        }

        event.log("Dependency call returned");
        return result;
    }

    private static long elapsedMillis(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }
}
