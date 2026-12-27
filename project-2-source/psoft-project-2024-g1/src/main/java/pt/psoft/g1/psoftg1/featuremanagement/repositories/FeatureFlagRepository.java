package pt.psoft.g1.psoftg1.featuremanagement.repositories;

import org.springframework.data.repository.CrudRepository;
import pt.psoft.g1.psoftg1.featuremanagement.model.FeatureFlag;

public interface FeatureFlagRepository extends CrudRepository<FeatureFlag, String> {
}
