package com.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

@Component
public class ParcelCursorCodec {

    private final ObjectMapper objectMapper;

    public ParcelCursorCodec(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public String encode(ParcelCursor cursor) {
        try {
            byte[] json = objectMapper.writeValueAsBytes(cursor);

            return Base64.getUrlEncoder()
                    .withoutPadding()
                    .encodeToString(json);

        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to encode cursor.", e);
        }
    }

    public ParcelCursor decode(String cursor) {
        try {
            byte[] json = Base64.getUrlDecoder().decode(cursor);

            ParcelCursor decoded = objectMapper.readValue(
                    new String(json, StandardCharsets.UTF_8),
                    ParcelCursor.class
            );

            if (decoded.createdAt() == null
                    || decoded.id() == null
                    || decoded.id().isBlank()) {
                throw new IllegalArgumentException();
            }

            return decoded;

        } catch (Exception e) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST,
                    "The provided cursor is invalid."
            );
        }
    }
}