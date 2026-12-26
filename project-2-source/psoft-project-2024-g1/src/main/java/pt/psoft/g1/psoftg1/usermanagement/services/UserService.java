package pt.psoft.g1.psoftg1.usermanagement.services;

import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import pt.psoft.g1.psoftg1.external.service.AuthAccount;
import pt.psoft.g1.psoftg1.external.service.AuthServiceClient;
import pt.psoft.g1.psoftg1.usermanagement.model.Librarian;
import pt.psoft.g1.psoftg1.usermanagement.model.Reader;
import pt.psoft.g1.psoftg1.usermanagement.model.Role;
import pt.psoft.g1.psoftg1.usermanagement.model.User;
import pt.psoft.g1.psoftg1.usermanagement.repositories.UserRepository;

import java.util.List;

@Service
@RequiredArgsConstructor
public class UserService {
	private final UserRepository userRepo;
	private final AuthServiceClient authService;

	public List<User> findByNameLike(String name) {
		return this.userRepo.findByNameNameContainsIgnoreCase(name);
	}

	/**
	 * Returns the local copy of the token's owner. Only the first request of a user the library does not know yet
	 * calls lms-authnusers; after that the library keeps working if that service is down.
	 */
	public User getAuthenticatedUser(Authentication authentication) {
		if (authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)) {
			throw new AccessDeniedException("User is not logged in");
		}

		// the subject is "id,username", with the id of the account in lms-authnusers
		final Long authId = Long.valueOf(jwt.getSubject().split(",")[0]);
		return userRepo.findByAuthId(authId).orElseGet(() -> linkAccount(jwt));
	}

	private User linkAccount(Jwt jwt) {
		final AuthAccount account = authService.getOwnAccount(jwt.getTokenValue());
		final User user = userRepo.findByUsername(account.username())
				.orElseGet(() -> isLibrarian(jwt) ? Librarian.newLibrarian(account.username(), account.fullName())
						: Reader.newReader(account.username(), account.fullName()));
		if (user.getAuthId() != null) {
			// never hand an existing user over to a different account
			throw new AccessDeniedException("Username is linked to another account");
		}
		user.setAuthId(account.id());
		return userRepo.save(user);
	}

	private static boolean isLibrarian(Jwt jwt) {
		return List.of(jwt.getClaimAsString("roles").split(" ")).contains(Role.LIBRARIAN);
	}
}
