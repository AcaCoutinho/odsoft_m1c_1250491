package pt.psoft.g1.psoftg1.bookmanagement.repositories;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import pt.psoft.g1.psoftg1.bookmanagement.model.Book;

import java.util.List;

/** Read only. Apart from BookRepository while the feature has a flag, so it can be removed as a whole. */
public interface RelatedBooksRepository extends Repository<Book, Long> {

    boolean existsByIsbnIsbn(String isbn);

    @Query("SELECT b " +
            "FROM Book b, Book other " +
            "WHERE other.isbn.isbn = :isbn AND b.pk <> other.pk " +
            "AND (b.genre = other.genre OR EXISTS " +
                "(SELECT a FROM Author a WHERE a MEMBER OF b.authors AND a MEMBER OF other.authors)) " +
            "ORDER BY b.title.title")
    List<Book> findRelated(@Param("isbn") String isbn, Pageable pageable);
}
