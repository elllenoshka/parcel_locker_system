package com.api.dto;

public record CurrentUserResponse(
        String id,
        String login,
        String name,
        String role,
        String phone
) {}
