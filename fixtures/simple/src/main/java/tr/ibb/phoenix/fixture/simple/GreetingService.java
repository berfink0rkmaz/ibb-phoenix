package tr.ibb.phoenix.fixture.simple;

public class GreetingService {
    private final GreetingFormatter formatter;

    public GreetingService() {
        this(new GreetingFormatter());
    }

    public GreetingService(GreetingFormatter formatter) {
        this.formatter = formatter;
    }

    public Greeting greet(Person person) {
        return new Greeting(formatter.format(person));
    }

    public Greeting greet(String name) {
        return greet(new Person(name));
    }
}
