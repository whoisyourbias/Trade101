package com.trade101.domain.member.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public final class AuthRequests {
    private AuthRequests() {
    }

    public record EmailRequest(@NotBlank @Size(max = 1024) String email) {
    }

    public record ConfirmRequest(@NotNull @Size(max = 128) String token, @NotNull @Size(max = 256) String password) {
        @Override
        public String toString() {
            return "ConfirmRequest[REDACTED]";
        }
    }

    public record LoginRequest(@NotBlank @Size(max = 1024) String email, @NotNull @Size(max = 256) String password) {
        @Override
        public String toString() {
            return "LoginRequest[REDACTED]";
        }
    }

    public record ResetRequest(@NotNull @Size(max = 128) String token, @NotNull @Size(max = 256) String newPassword) {
        @Override
        public String toString() {
            return "ResetRequest[REDACTED]";
        }
    }
}
