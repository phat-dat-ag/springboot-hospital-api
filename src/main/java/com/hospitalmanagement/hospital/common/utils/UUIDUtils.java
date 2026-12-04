package com.hospitalmanagement.hospital.common.utils;

import com.hospitalmanagement.hospital.common.exception.ErrorCode;

import java.util.UUID;

public final class UUIDUtils {
    private UUIDUtils() {
    }

    public static UUID parseUserId(String authenticatedSubject) {
        try {
            UUID userId = UUID.fromString(authenticatedSubject);

            if (userId.toString().equalsIgnoreCase(authenticatedSubject)) {
                return userId;
            }
        } catch (IllegalArgumentException | NullPointerException ignored) {
            // Missing and malformed subjects use the same safe rejection.
        }

        throw RejectRequestUtils.reject(
                "parse.userId",
                "authentication",
                "Authenticated subject is not a canonical UUID",
                ErrorCode.INVALID_ACTOR_ID
        );
    }
}
