package com.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public class FreeCells {
    @JsonProperty("S")
    private final long s;

    @JsonProperty("M")
    private final long m;

    @JsonProperty("L")
    private final long l;

    public FreeCells(long s, long m, long l) {
        if (s < 0 || m < 0 || l < 0) {
            throw new IllegalArgumentException(String.format(
                    "Parameters can't be negative: s=%s, m=%s, l=%s",
                    s, m, l)
            );
        }
        this.s = s;
        this.m = m;
        this.l = l;
    }

    public long getS() {
        return s;
    }

    public long getM() {
        return m;
    }

    public long getL() {
        return l;
    }
}
