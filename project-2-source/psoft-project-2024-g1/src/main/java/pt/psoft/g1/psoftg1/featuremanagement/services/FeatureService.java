package pt.psoft.g1.psoftg1.featuremanagement.services;

import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.psoft.g1.psoftg1.exceptions.NotFoundException;
import pt.psoft.g1.psoftg1.featuremanagement.model.FeatureFlag;
import pt.psoft.g1.psoftg1.featuremanagement.repositories.FeatureFlagRepository;

import java.util.Set;

@Service
@RequiredArgsConstructor
public class FeatureService {
	public static final String RELATED_BOOKS = "related-books";

	/** The features that have a flag. Remove the name, and the checks in the code, once a feature is on for good. */
	private static final Set<String> FEATURES = Set.of(RELATED_BOOKS);

	private static final Logger LOG = LoggerFactory.getLogger(FeatureService.class);

	private final FeatureFlagRepository repository;

	// ponytail: one query by primary key each time, so a change is immediate. Cache it for a few seconds if it ever weighs.
	public FeatureFlag find(final String name) {
		if (!FEATURES.contains(name)) {
			throw new NotFoundException(FeatureFlag.class, name);
		}
		return repository.findById(name).orElseGet(() -> new FeatureFlag(name));
	}

	/** @param author subject of the token, "id,username" */
	@Transactional
	public FeatureFlag change(final String name, final ChangeFeatureRequest request, final String author) {
		final FeatureFlag flag = find(name);
		final FeatureFlag.State before = flag.getState();
		flag.change(request.state(), request.betaUsers(), author);
		// Only the id of the account goes to the log
		LOG.info("feature={} changed from={} to={} betaUsers={} by={}", name, before, flag.getState(),
				flag.getBetaUsers().size(), author.split(",")[0]);
		return repository.save(flag);
	}
}
