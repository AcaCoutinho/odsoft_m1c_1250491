package pt.psoft.g1.psoftg1.bookmanagement.unit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import pt.psoft.g1.psoftg1.bookmanagement.model.Book;
import pt.psoft.g1.psoftg1.bookmanagement.repositories.RelatedBooksRepository;
import pt.psoft.g1.psoftg1.bookmanagement.services.RelatedBooksService;
import pt.psoft.g1.psoftg1.exceptions.NotFoundException;
import pt.psoft.g1.psoftg1.featuremanagement.model.FeatureFlag;
import pt.psoft.g1.psoftg1.featuremanagement.model.FeatureFlag.State;
import pt.psoft.g1.psoftg1.featuremanagement.services.FeatureService;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class RelatedBooksServiceTest {
    private static final String ISBN = "9782826012092";

    @Mock
    private RelatedBooksRepository repository;
    @Mock
    private FeatureService featureService;
    @InjectMocks
    private RelatedBooksService service;

    private final FeatureFlag flag = new FeatureFlag(FeatureService.RELATED_BOOKS);

    @BeforeEach
    void setUp() {
        given(featureService.find(FeatureService.RELATED_BOOKS)).willReturn(flag);
    }

    @Test
    void theAudienceGetsTheBooks() {
        flag.change(State.BETA, Set.of("ana@mail.pt"), "1,maria@gmail.com");
        final Book related = mock(Book.class);
        given(repository.existsByIsbnIsbn(ISBN)).willReturn(true);
        given(repository.findRelated(eq(ISBN), any())).willReturn(List.of(related));

        assertThat(service.findRelated(ISBN, "ana@mail.pt")).containsExactly(related);
    }

    @Test
    void theOthersGetNotFoundAndNothingRuns() {
        flag.change(State.BETA, Set.of("ana@mail.pt"), "1,maria@gmail.com");

        assertThatThrownBy(() -> service.findRelated(ISBN, "rui@mail.pt"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        verifyNoInteractions(repository);
    }

    @Test
    void unknownBookIsNotFound() {
        flag.change(State.ON, null, "1,maria@gmail.com");
        given(repository.existsByIsbnIsbn(ISBN)).willReturn(false);

        assertThatThrownBy(() -> service.findRelated(ISBN, "rui@mail.pt")).isInstanceOf(NotFoundException.class);
    }

    @Test
    void theDarkLaunchDoesTheWork() {
        flag.change(State.DARK, null, "1,maria@gmail.com");

        service.runDark(ISBN);

        verify(repository, timeout(2000)).findRelated(eq(ISBN), any());
    }

    @ParameterizedTest
    @EnumSource(value = State.class, names = "DARK", mode = EnumSource.Mode.EXCLUDE)
    void theOtherStatesDoNotRunInTheDark(State state) {
        flag.change(state, null, "1,maria@gmail.com");

        service.runDark(ISBN);

        verify(featureService, timeout(2000)).find(FeatureService.RELATED_BOOKS);
        verify(repository, after(100).never()).findRelated(any(), any());
    }

    @Test
    void aFailureInTheDarkDoesNotStopTheNextOnes() {
        flag.change(State.DARK, null, "1,maria@gmail.com");
        given(repository.findRelated(any(), any())).willThrow(new IllegalStateException("database"));

        service.runDark(ISBN);
        service.runDark("9780306406157");

        verify(repository, timeout(2000)).findRelated(eq("9780306406157"), any());
    }
}
