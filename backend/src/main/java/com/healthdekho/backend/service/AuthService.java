
package com.healthdekho.backend.service;

import com.healthdekho.backend.dto.AuthResponse;
import com.healthdekho.backend.dto.LoginRequest;
import com.healthdekho.backend.entity.Customer;
import com.healthdekho.backend.repository.CustomerRepository;
import com.healthdekho.backend.security.JwtService;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AuthService {

    private final CustomerRepository customerRepository;
    private final JwtService jwtService;
    private final String sharedPassword;

    public AuthService(
            CustomerRepository customerRepository,
            JwtService jwtService,
            @Value("${app.auth.shared-password}") String sharedPassword
    ) {
        this.customerRepository = customerRepository;
        this.jwtService = jwtService;
        this.sharedPassword = sharedPassword;
    }

    public AuthResponse login(LoginRequest request) {

        String email = request.email().trim().toLowerCase();
        String password = request.password();

        // Find the customer using the registered email.
        Customer customer = customerRepository.findByEmail(email)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Invalid email or password"
                ));

        // Compare the submitted password with the shared environment password.
        if (!sharedPassword.equals(password)) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Invalid email or password"
            );
        }

        // Generate JWT using the customer's email.
        String token = jwtService.generateToken(customer.getEmail());

        return new AuthResponse(
                token,
                "Bearer",
                customer.getId(),
                customer.getFullName(),
                customer.getEmail()
        );
    }
}
