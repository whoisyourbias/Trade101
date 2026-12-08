package com.trade101.domain.member.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public final class KiwoomConnectionRequests {
    private KiwoomConnectionRequests() {
    }

    public record ConnectRequest(@NotBlank @Size(max = 4096) String appKey,
                                 @NotBlank @Size(max = 4096) String secretKey,
                                 @NotNull @Size(max = 256) String currentPassword) {
        @Override
        public String toString() {
            return "ConnectRequest[REDACTED]";
        }
    }

    public record DisconnectRequest(@NotNull @Size(max = 256) String currentPassword) {
        @Override
        public String toString() {
            return "DisconnectRequest[REDACTED]";
        }
    }
}
