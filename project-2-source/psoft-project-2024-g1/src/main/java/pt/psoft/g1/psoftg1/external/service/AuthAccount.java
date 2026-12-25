package pt.psoft.g1.psoftg1.external.service;

/** Account as returned by lms-authnusers (its UserView). */
public record AuthAccount(Long id, String username, String fullName) {
}
