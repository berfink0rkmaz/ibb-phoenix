package tr.ibb.phoenix.api;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

import java.io.IOException;
import java.util.Map;

/**
 * Turns errors from the REST endpoints in this package into {"error": "..."} JSON answers.
 * Limited to {@code tr.ibb.phoenix.api} so the Thymeleaf web pages keep their own error handling.
 */
@RestControllerAdvice(basePackages = "tr.ibb.phoenix.api")
public class ApiExceptionHandler {
    @ExceptionHandler(InvalidUploadException.class)
    public ResponseEntity<Map<String, String>> invalidUpload(InvalidUploadException exception) {
        return error(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<Map<String, String>> missingFile(MissingServletRequestPartException exception) {
        return error(HttpStatus.BAD_REQUEST, "Multipart part 'file' is required");
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, String>> tooLarge(MaxUploadSizeExceededException exception) {
        return error(HttpStatus.PAYLOAD_TOO_LARGE, "Uploaded file is too large");
    }

    @ExceptionHandler(IOException.class)
    public ResponseEntity<Map<String, String>> processingFailed(IOException exception) {
        String message = exception.getMessage() == null
                ? exception.getClass().getSimpleName() : exception.getMessage();
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "Processing failed: " + message);
    }

    private static ResponseEntity<Map<String, String>> error(HttpStatus status, String message) {
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("error", message));
    }
}
