package pt.psoft.g1.psoftg1.usermanagement.model;

import jakarta.persistence.Entity;

@Entity
public class Reader extends User {
    protected Reader() {
        // for ORM only
    }

    private Reader(final String username, final String name) {
        super(username, name);
    }

    public static Reader newReader(final String username, final String name) {
        return new Reader(username, name);
    }
}
