package com.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public class RedirectConflictException extends ResponseStatusException {
    private final String code;

    public RedirectConflictException(String code, String detail) {
        super(HttpStatus.CONFLICT, detail);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
