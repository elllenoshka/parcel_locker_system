
package com.service;

import com.api.dto.CurrentUserResponse;
import com.api.dto.LoginRequest;
import com.db.entity.AppUserEntity;
import com.db.repository.AppUserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AuthService {

    private final AppUserRepository appUserRepository;

    public AuthService(AppUserRepository appUserRepository) {
        this.appUserRepository = appUserRepository;
    }

    public CurrentUserResponse login(LoginRequest request) {

        AppUserEntity user = appUserRepository
                .findByLogin(request.login())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Incorrect login or password."
                ));

        if (!appUserRepository.verifyPassword(
                request.login(),
                request.password()
        )) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Incorrect login or password."
            );
        }

        return new CurrentUserResponse(
                user.getId(),
                user.getLogin(),
                user.getName(),
                user.getRole(),
                user.getPhone()
        );
    }

    public CurrentUserResponse getCurrentUser(String userId) {
        AppUserEntity user = appUserRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Unauthorized."
                ));

        return new CurrentUserResponse(
                user.getId(),
                user.getLogin(),
                user.getName(),
                user.getRole(),
                user.getPhone()
        );
    }
}
