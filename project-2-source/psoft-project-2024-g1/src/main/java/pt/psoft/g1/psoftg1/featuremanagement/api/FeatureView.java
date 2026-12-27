package pt.psoft.g1.psoftg1.featuremanagement.api;

import pt.psoft.g1.psoftg1.featuremanagement.model.FeatureFlag;

import java.time.Instant;
import java.util.List;

public record FeatureView(String name, FeatureFlag.State state, List<String> betaUsers, String modifiedBy,
		Instant modifiedAt) {

	public FeatureView {
		betaUsers = List.copyOf(betaUsers);
	}

	static FeatureView of(final FeatureFlag flag) {
		return new FeatureView(flag.getName(), flag.getState(), flag.getBetaUsers().stream().sorted().toList(),
				flag.getModifiedBy(), flag.getModifiedAt());
	}
}
