package tr.ibb.phoenix.fixture.simple;

import java.io.Serializable;

public final class Person implements Serializable {
    private static final long serialVersionUID = 1L;
    private final String name;

    public Person(String name) {
        NameValidator.requireValid(name);
        this.name = name.trim();
    }

    public String getName() {
        return name;
    }
}
