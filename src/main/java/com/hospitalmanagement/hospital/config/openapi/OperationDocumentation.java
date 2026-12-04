package com.hospitalmanagement.hospital.config.openapi;

import com.hospitalmanagement.hospital.common.response.APIResponse;
import com.hospitalmanagement.hospital.config.OpenApiConfig;

import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.PathItem.HttpMethod;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import org.springframework.core.ResolvableType;

import java.util.Objects;

import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

final class OperationDocumentation {
    public static final String HOSPITAL = "/api/v1/hospital";
    public static final String ENCOUNTERS = HOSPITAL + "/encounters";
    public static final String OUTPATIENT = HOSPITAL + "/outpatient";

    public static final Response BAD_REQUEST = response(400, "Invalid request");
    public static final Response STAFF_REQUIRED = response(403, "STAFF authority required");
    public static final Response DOCTOR_REQUIRED = response(403, "Current doctor identity required");
    public static final Response DOCTOR_LOOKUP_LIMIT = response(
            503,
            "Hospital's doctor account lookup capacity is exhausted"
    );
    public static final Response MISSING_KEY_OR_UNEXPECTED_FAILURE = response(
            500,
            "Missing Idempotency-Key or an unexpected request failure"
    );

    private static final Response AUTHENTICATION_REQUIRED = response(
            401,
            "Missing or invalid authentication"
    );
    private static final Response ACCESS_DENIED = response(
            403,
            "Required role or resource permission missing"
    );

    private final OpenAPI openApi;
    private final Content errorContent;

    public OperationDocumentation(OpenAPI openApi) {
        this.openApi = openApi;

        var errorType = ResolvableType.forClassWithGenerics(APIResponse.class, Void.class);
        var error = ModelConverters.getInstance(openApi.getOpenapi().startsWith("3.1"))
                .resolveAsResolvedSchema(new AnnotatedType(errorType.getType()).resolveAsRef(true));

        var components = openApi.getComponents();

        error.referencedSchemas.forEach((name, schema) -> {
            if (components.getSchemas() == null || !components.getSchemas().containsKey(name)) {
                if (error.schema.get$ref().endsWith("/" + name)) {
                    schema.getProperties().remove("data");
                }

                components.addSchemas(name, schema);
            }
        });

        errorContent = new Content().addMediaType(
                APPLICATION_JSON_VALUE,
                new MediaType().schema(error.schema)
        );
    }

    public void describe(
            HttpMethod method,
            String path,
            String summary,
            Response... responses
    ) {
        var item = openApi.getPaths().get(path);
        var operation = item == null
                ? null
                : item.readOperationsMap().get(method);

        if (operation == null) {
            return;
        }

        operation.setSummary(summary);

        Content successContent = operation.getResponses().entrySet().stream()
                .filter(entry -> entry.getKey().startsWith("2"))
                .map(entry -> entry.getValue().getContent())
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);

        var documented = new ApiResponses();

        for (Response response : responses) {
            addResponse(documented, response, successContent);
        }

        if (operation.getSecurity() != null && operation.getSecurity().stream()
                .anyMatch(requirement ->
                        requirement.containsKey(OpenApiConfig.BEARER_AUTH)
                )
        ) {
            if (!documented.containsKey("401")) {
                addResponse(documented, AUTHENTICATION_REQUIRED, successContent);
            }

            if (!documented.containsKey("403")) {
                addResponse(documented, ACCESS_DENIED, successContent);
            }
        }

        operation.setResponses(documented);
    }

    public static Response response(int status, String description) {
        return new Response(status, description);
    }

    private void addResponse(
            ApiResponses responses,
            Response response,
            Content successContent
    ) {
        int status = response.status();

        String description = response.description();

        if (status == 401 || status == 403) {
            description += ". Security filter rejections may be bodyless.";
        }

        ApiResponse entry = new ApiResponse().description(description);

        if (status >= 400) {
            entry.setContent(errorContent);
        } else if (status != 204) {
            entry.setContent(successContent);
        }

        responses.addApiResponse(Integer.toString(status), entry);
    }

    public record Response(
            int status,
            String description
    ) {
    }
}
