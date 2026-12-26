package pt.psoft.g1.psoftg1.usermanagement.repositories;

import pt.psoft.g1.psoftg1.usermanagement.model.User;

import java.util.List;
import java.util.Optional;

public interface UserRepository {
	<S extends User> S save(S entity);

	Optional<User> findByAuthId(Long authId);

	Optional<User> findByUsername(String username);

	List<User> findByNameNameContainsIgnoreCase(String name);

	void delete(User user);
}
