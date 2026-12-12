package tr.ibb.phoenix.fixture.simple;

public final class Greeting {
    private final String text;

    public Greeting(String text) {
        this.text = text;
    }

    public String getText() {
        return text;
    }

    @Override
    public String toString() {
        return text;
    }
}
