package pt.psoft.g1.psoftg1.featuremanagement.services;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import pt.psoft.g1.psoftg1.featuremanagement.model.FeatureFlag;

import java.util.Set;

/** @param betaUsers usernames; null keeps the current ones */
public record ChangeFeatureRequest(@NotNull FeatureFlag.State state, Set<@NotBlank String> betaUsers) {
	public ChangeFeatureRequest {
		betaUsers = betaUsers == null ? null : Set.copyOf(betaUsers);
	}
}
