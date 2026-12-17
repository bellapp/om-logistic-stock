package com.alomrane.sigr.exception;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

  @ExceptionHandler(BusinessException.class)
  public ResponseEntity<Map<String, String>> handleBusiness(BusinessException e) {
    return ResponseEntity
            .badRequest()
            .body(Map.of("message", e.getMessage()));
  }

  @ExceptionHandler(ResourceNotFoundException.class)
  public ResponseEntity<Map<String, String>> handleNotFound(ResourceNotFoundException e) {
    return ResponseEntity
            .status(HttpStatus.NOT_FOUND)
            .body(Map.of("message", e.getMessage()));
  }

  /** Erreurs HTTP explicites (404, 409, 429…) : même format {"message": ...} que les autres erreurs de l'API. */
  @ExceptionHandler(ResponseStatusException.class)
  public ResponseEntity<Map<String, String>> handleStatus(ResponseStatusException e) {
    return ResponseEntity
            .status(e.getStatusCode())
            .body(Map.of("message", e.getReason() == null ? "Erreur" : e.getReason()));
  }
}