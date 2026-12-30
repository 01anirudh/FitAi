package com.fitai.userservice.service;

import com.fitai.userservice.dto.RegisterRequest;
import com.fitai.userservice.dto.UserResponse;
import com.fitai.userservice.model.User;
import com.fitai.userservice.reposiroty.UserRepository;
import jakarta.validation.Valid;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Service
public class UserService {

    private static final Logger log = LoggerFactory.getLogger(UserService.class);

    private final UserRepository repository;

    public UserService(UserRepository repository) {
        this.repository = repository;
    }

    public UserResponse registerUser(@Valid RegisterRequest request) {

        if (repository.existsByEmail(request.getEmail())) {
            throw new RuntimeException("Email already exists");
        }

        User user = new User();
        user.setEmail(request.getEmail());
        user.setFirstName(request.getFirstName());
        user.setLastName(request.getLastName());

        User savedUser = repository.save(user);
        return mapToResponse(savedUser);
    }

    public UserResponse getUserProfile(String userId) {
        User user = repository.findByKeycloakId(userId)
                .orElseThrow(() -> new RuntimeException("User Not Found"));
        return mapToResponse(user);
    }

    public Boolean existByUserId(String userId) {
        return repository.existsByKeycloakId(userId);
    }

    /**
     * Sync a Keycloak user into the local database.
     * Uses the Keycloak subject UUID as the user's local ID so that
     * activity-service and ai-service can reference users by Keycloak ID.
     */
    public UserResponse syncKeycloakUser(String keycloakId, String email,
                                          String firstName, String lastName) {
        // Case 1: User already synced via Keycloak — return existing record
        Optional<User> byKeycloakId = repository.findByKeycloakId(keycloakId);
        if (byKeycloakId.isPresent()) {
            return mapToResponse(byKeycloakId.get());
        }

        // Never link an existing profile based on an email claim.
        // Case 3: Completely new user — create local record
        try {
            User user = new User();
            user.setKeycloakId(keycloakId);
            user.setEmail(email != null && !email.isBlank() ? email : keycloakId + "@keycloak.local");
            user.setFirstName(firstName != null ? firstName : "");
            user.setLastName(lastName != null ? lastName : "");

            User savedUser = repository.save(user);
            return mapToResponse(savedUser);
        } catch (DataIntegrityViolationException e) {
            // Race condition: another concurrent request already inserted — just fetch it
            return repository.findByKeycloakId(keycloakId)
                    .map(this::mapToResponse)
                    .orElseThrow(() -> new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT));
        }
    }

    private UserResponse mapToResponse(User user) {
        UserResponse response = new UserResponse();
        response.setId(user.getId());
        response.setEmail(user.getEmail());
        response.setFirstName(user.getFirstName());
        response.setLastName(user.getLastName());
        response.setCreatedAt(user.getCreatedAt());
        response.setUpdatedAt(user.getUpdatedAt());
        return response;
    }
}
