package com.example.order;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

class OrderConflictException extends RuntimeException {}
@ResponseStatus(HttpStatus.FORBIDDEN)
class OrderDeniedException extends RuntimeException {}

@RestControllerAdvice
class OrderAdvice {
    @ExceptionHandler(OrderConflictException.class)
    public ResponseEntity<Problem> handle(OrderConflictException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new Problem("Order conflict"));
    }
}
