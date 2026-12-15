
package com.api.dto;

import jakarta.validation.constraints.Pattern;

public record UpdateRecipientPhoneRequest(
        @Pattern(
                regexp = "^\\+380[0-9]{9}$",
                message = "Recipient phone must contain 13 digits and must start with +380."
        )
        String recipientPhone
) {
}
