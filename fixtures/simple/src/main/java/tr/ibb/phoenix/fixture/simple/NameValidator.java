package tr.ibb.phoenix.fixture.simple;

public final class NameValidator {
    private NameValidator() {
    }

    public static void requireValid(String name) {
        if (name == null || name.trim().isEmpty()) {
            throw new InvalidNameException("Name must not be blank");
        }
    }
}
