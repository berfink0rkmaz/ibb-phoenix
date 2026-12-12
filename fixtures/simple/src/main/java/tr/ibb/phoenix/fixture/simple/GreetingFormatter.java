package tr.ibb.phoenix.fixture.simple;

public class GreetingFormatter {
    public String format(Person person) {
        return "Hello, " + person.getName() + "!";
    }
}
