package com.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

public record CreateParcelRequest(
        @NotBlank(message = "Locker ID must not be blank.")
        String lockerId,

        @NotBlank(message = "Parcel size must not be blank.")
        @Pattern(
                regexp = "[SML]",
                message = "Parcel size must be one of: S, M, L."
        )
        String size,

        @JsonProperty("weightG")
        @Positive(message = "Parcel weight must be greater than zero.")
        int weight,

        @Pattern(
                regexp = "^\\+380[0-9]{9}$",
                message = "Recipient phone must start with +380 and contain 9 following digits."
        )
        String recipientPhone
) {
}
