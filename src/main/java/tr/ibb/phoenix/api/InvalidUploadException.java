package tr.ibb.phoenix.api;

/** Signals a client-side problem with an uploaded file; answered with HTTP 400. */
class InvalidUploadException extends RuntimeException {
    InvalidUploadException(String message) {
        super(message);
    }
}
