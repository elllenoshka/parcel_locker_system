package com.parcellocker.dpc.api;

import com.fasterxml.jackson.annotation.JsonProperty;

public record ComputeResponse(

        @JsonProperty("value")
        double value,

        @JsonProperty("reference")
        double reference,

        @JsonProperty("error")
        double error,

        @JsonProperty("wall_s")
        double wallSeconds,

        @JsonProperty("workers")
        int workers,

        @JsonProperty("n")
        int n,

        @JsonProperty("method")
        String method,

        @JsonProperty("order")
        String order,

        @JsonProperty("accumulation_mode")
        String accumulationMode,

        @JsonProperty("a")
        double a,

        @JsonProperty("b")
        double b

) {
}