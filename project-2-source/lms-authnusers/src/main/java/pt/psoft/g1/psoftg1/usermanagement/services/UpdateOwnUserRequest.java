package pt.psoft.g1.psoftg1.usermanagement.services;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Size;

/** Null fields are left unchanged. */
public record UpdateOwnUserRequest(@Email @Size(min = 1) String username, String fullName, String password) {
}
