package pt.psoft.g1.psoftg1.bootstrapping;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import pt.psoft.g1.psoftg1.usermanagement.model.Librarian;
import pt.psoft.g1.psoftg1.usermanagement.model.Reader;
import pt.psoft.g1.psoftg1.usermanagement.model.User;
import pt.psoft.g1.psoftg1.usermanagement.repositories.UserRepository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Component
@RequiredArgsConstructor
@Profile("bootstrap")
@Order(1)
public class UserBootstrapper implements CommandLineRunner {

    private final UserRepository userRepository;
    private final JdbcTemplate jdbcTemplate;
    private List<String> queriesToExecute = new ArrayList<>();

    /** Password of every sample account; when empty, each one keeps the public password written below. */
    @Value("${bootstrap.password:}")
    private String bootstrapPassword = "";

    @Override
    @Transactional
    public void run(final String... args) {
        createReaders();
        createLibrarian();
        executeQueries();
    }

    private void createReaders() {
        // Same readers as the library service bootstrap, which links them to these accounts by username
        createReader("manuel@gmail.com", "Manuelino123!", "Manuel Sarapinto das Coives");
        createReader("joao@gmail.com", "Joaoratao!123", "João Ratao");
        createReader("pedro@gmail.com", "Pedrodascenas!123", "Pedro Das Cenas");
        createReader("catarina@gmail.com", "Catarinamartins!123", "Catarina Martins");
        createReader("marcelo@gmail.com", "Marcelosousa!123", "Marcelo Rebelo de Sousa");
        createReader("luis@gmail.com", "Luismontenegro!123", "Luís Montenegro");
        createReader("antonio@gmail.com", "Antoniocosta!123", "António Costa");
        createReader("andre@gmail.com", "Andreventura!123", "André Ventura");
    }

    private void createReader(final String username, final String password, final String name) {
        if (userRepository.findByUsername(username).isEmpty()) {
            userRepository.save(Reader.newReader(username, passwordOr(password), name));
        }
    }

    private void createLibrarian() {
        // Maria
        if (userRepository.findByUsername("maria@gmail.com").isEmpty()) {
            final User maria = Librarian.newLibrarian("maria@gmail.com", passwordOr("Mariaroberta!123"), "Maria Roberta");
            userRepository.save(maria);
        }
    }

    private String passwordOr(final String publicPassword) {
        return bootstrapPassword.isEmpty() ? publicPassword : bootstrapPassword;
    }

    private void executeQueries() {
        for (String query : queriesToExecute) {
            jdbcTemplate.update(query);
        }
    }
}
