package design.seekfolio.shared;

import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * What a caller sees when a request fails inside the application: a fixed body, never a stack trace,
 * a class name, an SQL statement or a datasource address. A driver's message can carry any of those,
 * so it is not sent and not logged either; the log line names the exception class and nothing else.
 *
 * <p>Failures Spring MVC itself classifies (a wrong method, an unreadable parameter) keep their
 * proper status through the parent class.
 */
@RestControllerAdvice
public class ApiErrorAdvice extends ResponseEntityExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ApiErrorAdvice.class);

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, String>> internalError(Exception e) {
        LOG.error("request failed: {}", e.getClass().getSimpleName());
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("error", "internal_error"));
    }
}
