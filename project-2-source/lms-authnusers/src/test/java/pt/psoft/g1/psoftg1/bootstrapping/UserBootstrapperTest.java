package pt.psoft.g1.psoftg1.bootstrapping;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import pt.psoft.g1.psoftg1.usermanagement.model.User;
import pt.psoft.g1.psoftg1.usermanagement.repositories.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class UserBootstrapperTest {

    @ParameterizedTest
    @CsvSource({"'', Mariaroberta!123, true", "Private!123, Private!123, true", "Private!123, Mariaroberta!123, false"})
    void theConfiguredPasswordReplacesThePublicOne(String configured, String attempt, boolean accepted) {
        final UserRepository repository = mock(UserRepository.class);
        final UserBootstrapper bootstrapper = new UserBootstrapper(repository, null);
        ReflectionTestUtils.setField(bootstrapper, "bootstrapPassword", configured);

        bootstrapper.run();

        final ArgumentCaptor<User> users = ArgumentCaptor.forClass(User.class);
        verify(repository, atLeastOnce()).save(users.capture());
        final User maria = users.getAllValues().stream()
                .filter(u -> u.getUsername().equals("maria@gmail.com")).findFirst().orElseThrow();
        assertThat(new BCryptPasswordEncoder().matches(attempt, maria.getPassword())).isEqualTo(accepted);
    }
}
