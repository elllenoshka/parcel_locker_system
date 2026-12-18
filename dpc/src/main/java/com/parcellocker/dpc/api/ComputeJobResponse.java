package com.parcellocker.dpc.api;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Обгортка відповіді POST /v1/compute: {id, state, result}.
 * value, reference, error, wall_s, workers лежать у полі result.
 */
public record ComputeJobResponse(

        @JsonProperty("id")
        String id,

        @JsonProperty("state")
        String state,

        @JsonProperty("result")
        ComputeResponse result

) {
}