package pt.psoft.g1.psoftg1.usermanagement.unit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import pt.psoft.g1.psoftg1.external.service.AuthAccount;
import pt.psoft.g1.psoftg1.external.service.AuthServiceClient;
import pt.psoft.g1.psoftg1.usermanagement.model.Librarian;
import pt.psoft.g1.psoftg1.usermanagement.model.Reader;
import pt.psoft.g1.psoftg1.usermanagement.model.User;
import pt.psoft.g1.psoftg1.usermanagement.repositories.UserRepository;
import pt.psoft.g1.psoftg1.usermanagement.services.UserService;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Unit test of {@link UserService}: how the token's owner becomes a local user, with and without lms-authnusers.
 */
@ExtendWith(MockitoExtension.class)
class UserServiceTest {
    @Mock
    private UserRepository userRepo;
    @Mock
    private AuthServiceClient authService;
    @InjectMocks
    private UserService service;

    private static JwtAuthenticationToken token(String roles) {
        return new JwtAuthenticationToken(Jwt.withTokenValue("token").header("alg", "none")
                .subject("42,ana@gmail.com").claim("roles", roles).build());
    }

    private void givenAccount() {
        when(userRepo.findByAuthId(42L)).thenReturn(Optional.empty());
        when(authService.getOwnAccount("token")).thenReturn(new AuthAccount(42L, "ana@gmail.com", "Ana Silva"));
    }

    @Test
    void requiresAJwt() {
        final var basic = new UsernamePasswordAuthenticationToken("ana@gmail.com", "Anaanaana!1");
        assertThrows(AccessDeniedException.class, () -> service.getAuthenticatedUser(null));
        assertThrows(AccessDeniedException.class, () -> service.getAuthenticatedUser(basic));
    }

    @Test
    void knownUserDoesNotNeedTheAuthService() {
        final User ana = Reader.newReader("ana@gmail.com", "Ana Silva");
        when(userRepo.findByAuthId(42L)).thenReturn(Optional.of(ana));

        assertSame(ana, service.getAuthenticatedUser(token("READER")));
        verifyNoInteractions(authService);
    }

    @Test
    void bootstrapUserIsLinkedByUsername() {
        givenAccount();
        final User ana = Reader.newReader("ana@gmail.com", "Ana Silva");
        when(userRepo.findByUsername("ana@gmail.com")).thenReturn(Optional.of(ana));
        when(userRepo.save(ana)).thenReturn(ana);

        assertSame(ana, service.getAuthenticatedUser(token("READER")));
        assertEquals(42L, ana.getAuthId());
    }

    @Test
    void unknownUserIsCreatedWithTheTypeOfTheRole() {
        givenAccount();
        when(userRepo.findByUsername("ana@gmail.com")).thenReturn(Optional.empty());
        when(userRepo.save(any())).thenAnswer(i -> i.getArgument(0));

        assertInstanceOf(Reader.class, service.getAuthenticatedUser(token("READER")));
        assertInstanceOf(Librarian.class, service.getAuthenticatedUser(token("LIBRARIAN")));
    }

    @Test
    void userOfAnotherAccountIsNeverTakenOver() {
        givenAccount();
        final User other = Reader.newReader("ana@gmail.com", "Ana Silva");
        other.setAuthId(7L);
        when(userRepo.findByUsername("ana@gmail.com")).thenReturn(Optional.of(other));

        assertThrows(AccessDeniedException.class, () -> service.getAuthenticatedUser(token("READER")));
        verify(userRepo, never()).save(any());
    }
}
