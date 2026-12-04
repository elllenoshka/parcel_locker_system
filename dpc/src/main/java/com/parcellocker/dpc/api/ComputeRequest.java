package com.parcellocker.dpc.api;

import com.fasterxml.jackson.annotation.JsonProperty;

public record ComputeRequest(

        @JsonProperty("a")
        Double a,

        @JsonProperty("b")
        Double b,

        @JsonProperty("n")
        Integer n,

        @JsonProperty("workers")
        Integer workers,

        @JsonProperty("method")
        String method,

        @JsonProperty("order")
        String order,

        @JsonProperty("accumulation_mode")
        String accumulationMode

) {
}