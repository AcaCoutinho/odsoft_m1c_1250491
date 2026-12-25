package pt.psoft.g1.psoftg1.usermanagement.model;

import jakarta.persistence.Entity;

@Entity
public class Librarian extends User {
    protected Librarian() {
        // for ORM only
    }

    private Librarian(final String username, final String name) {
        super(username, name);
    }

    public static Librarian newLibrarian(final String username, final String name) {
        return new Librarian(username, name);
    }
}
