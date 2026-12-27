package pt.psoft.g1.psoftg1.featuremanagement.model;

import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

/**
 * Who sees a feature that is already deployed. It is in the database, so a change reaches every instance at the next
 * request, without a deploy or a restart.
 */
@Entity
@Table(name = "FEATURE_FLAG")
@Getter
public class FeatureFlag {
	public enum State {
		/** Does not run: the kill switch, and the state of a feature nobody has touched yet. */
		OFF,
		/** Dark launch: runs with the real requests, and its result is measured and thrown away. Nobody sees it. */
		DARK,
		/** Only the beta users see it. */
		BETA,
		/** Everybody sees it. */
		ON
	}

	@Id
	private String name;

	@Version
	private Long version;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private State state = State.OFF;

	/** Usernames. Kept in the other states, so turning the feature off does not lose the audience. */
	@ElementCollection(fetch = FetchType.EAGER)
	private Set<String> betaUsers = new HashSet<>();

	private String modifiedBy;
	private Instant modifiedAt;

	protected FeatureFlag() {
		// for ORM only
	}

	public FeatureFlag(final String name) {
		this.name = name;
	}

	/** @param newBetaUsers null keeps the current ones */
	public void change(final State newState, final Set<String> newBetaUsers, final String author) {
		state = newState;
		if (newBetaUsers != null) {
			betaUsers.clear();
			betaUsers.addAll(newBetaUsers);
		}
		modifiedBy = author;
		modifiedAt = Instant.now();
	}

	public Set<String> getBetaUsers() {
		return Set.copyOf(betaUsers);
	}

	public boolean isVisibleTo(final String username) {
		return state == State.ON || state == State.BETA && betaUsers.contains(username);
	}
}
