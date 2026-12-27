package pt.psoft.g1.psoftg1.bookmanagement.services;

import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import pt.psoft.g1.psoftg1.bookmanagement.model.Book;
import pt.psoft.g1.psoftg1.bookmanagement.repositories.RelatedBooksRepository;
import pt.psoft.g1.psoftg1.exceptions.NotFoundException;
import pt.psoft.g1.psoftg1.featuremanagement.model.FeatureFlag;
import pt.psoft.g1.psoftg1.featuremanagement.services.FeatureService;

import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Books by the same authors or of the same genre as another one, behind the flag {@link FeatureService#RELATED_BOOKS}.
 * Each use writes one line to the log, which ../feature.sh adds up over all the instances.
 */
@Service
@RequiredArgsConstructor
public class RelatedBooksService {
	private static final int LIMIT = 5;
	private static final Logger LOG = LoggerFactory.getLogger(RelatedBooksService.class);

	private final RelatedBooksRepository repository;
	private final FeatureService featureService;

	// One thread and a short queue: when the dark launch cannot keep up it skips requests, and never slows the real ones
	private final ExecutorService darkLaunch = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
			new ArrayBlockingQueue<>(100), new ThreadPoolExecutor.DiscardPolicy());

	/** Whoever is not in the audience gets the answer of something that does not exist. */
	public List<Book> findRelated(final String isbn, final String username) {
		final FeatureFlag flag = featureService.find(FeatureService.RELATED_BOOKS);
		if (!flag.isVisibleTo(username)) {
			log(flag, "hidden", 0, 0);
			// Not NotFoundException: this is no error, and that one writes a stack trace each time
			throw new ResponseStatusException(HttpStatus.NOT_FOUND);
		}
		if (!repository.existsByIsbnIsbn(isbn)) {
			throw new NotFoundException(Book.class, isbn);
		}
		return measured(flag, isbn);
	}

	/** Called for each book somebody looks at. In the dark state, does the same work and nobody gets the result. */
	public void runDark(final String isbn) {
		darkLaunch.execute(() -> {
			try {
				final FeatureFlag flag = featureService.find(FeatureService.RELATED_BOOKS);
				if (flag.getState() == FeatureFlag.State.DARK) {
					measured(flag, isbn);
				}
			} catch (RuntimeException e) {
				LOG.warn("The dark launch failed; the reader was not affected", e);
			}
		});
	}

	private List<Book> measured(final FeatureFlag flag, final String isbn) {
		final long start = System.nanoTime();
		String outcome = "error";
		int found = 0;
		try {
			final List<Book> books = repository.findRelated(isbn, PageRequest.of(0, LIMIT));
			found = books.size();
			outcome = "ok";
			return books;
		} finally {
			log(flag, outcome, found, System.nanoTime() - start);
		}
	}

	private static void log(final FeatureFlag flag, final String outcome, final int books, final long nanos) {
		LOG.info("feature={} state={} outcome={} books={} us={}", flag.getName(), flag.getState(), outcome, books,
				TimeUnit.NANOSECONDS.toMicros(nanos));
	}

	@PreDestroy
	void stop() {
		darkLaunch.shutdownNow();
	}
}
