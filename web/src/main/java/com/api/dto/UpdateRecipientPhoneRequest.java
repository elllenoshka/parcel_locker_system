
package com.api.dto;

import jakarta.validation.constraints.Pattern;

public record UpdateRecipientPhoneRequest(
        @Pattern(
                regexp = "^\\+380[0-9]{9}$",
                message = "Recipient phone must start with +380 and contain 9 following digits."
        )
        String recipientPhone
) {
}
