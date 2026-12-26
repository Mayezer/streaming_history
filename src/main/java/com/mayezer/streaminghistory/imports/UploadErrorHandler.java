package com.mayezer.streaminghistory.imports;

import java.util.UUID;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.core.annotation.Order;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;

// O limite multipart pode falhar antes de um controller ser selecionado.
@ControllerAdvice
@Order(0)
public class UploadErrorHandler {
    @ExceptionHandler(MultipartException.class)
    Object upload(MultipartException exception, Model model, HttpServletResponse response, HttpServletRequest request) {
        boolean tooLarge = exception instanceof MaxUploadSizeExceededException;
        if (request.getRequestURI().startsWith("/api/frontend/imports")) {
            return ResponseEntity.status(tooLarge ? 413 : 400).body(java.util.Map.of(
                    "message", tooLarge ? "O envio excede o limite. Use CSV de até 10 MiB."
                            : "Envio inválido. Selecione o arquivo e tente novamente.",
                    "reference", UUID.randomUUID().toString()));
        }
        response.setStatus(tooLarge ? 413 : 400);
        model.addAttribute("message", tooLarge ? "O envio excede o limite. Use CSV de até 10 MiB, modelo de até 10 MB ou exportação pessoal de até 50 MB."
                : "Envio inválido. Selecione o arquivo e tente novamente.");
        model.addAttribute("correlationId", UUID.randomUUID().toString());
        return "history-error";
    }
}
