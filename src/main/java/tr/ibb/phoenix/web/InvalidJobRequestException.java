package tr.ibb.phoenix.web;

/** A web job request that cannot be started, for example because the file is not a JAR. */
public class InvalidJobRequestException extends RuntimeException {
    public InvalidJobRequestException(String message) {
        super(message);
    }
}
