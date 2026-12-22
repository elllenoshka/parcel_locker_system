
package com.api.dto;

import jakarta.validation.constraints.NotBlank;

public record RedirectParcelRequest(
        @NotBlank(message = "targetLockerId is required.")
        String targetLockerId
) {}
