package com.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

public record CreateParcelRequest(
        @NotBlank
        String lockerId,

        @NotBlank
        @Pattern(regexp = "[SML]")
        String size,

        @JsonProperty("weightG")
        @Positive(message = "Parcel weight must be greater than zero.")
        int weight,

        String recipientPhone
) {
}
