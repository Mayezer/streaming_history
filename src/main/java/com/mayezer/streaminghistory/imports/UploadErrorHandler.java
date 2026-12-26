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
        String path = request.getRequestURI();
        if ((path.equals("/api/frontend/data/restore/validate") || path.equals("/data/restore/validate")) && request.getSession(false) != null)
            com.mayezer.streaminghistory.portability.DataPreviews.invalidate(request.getSession(false));
        if (path.startsWith("/api/frontend/")) {
            String limit = path.startsWith("/api/frontend/imports") ? "Use CSV de até 10 MiB."
                    : path.startsWith("/api/frontend/data") ? "Use exportação pessoal de até 50 MB."
                    : "Use modelo de até 10 MB e checksum de até 128 bytes.";
            return ResponseEntity.status(tooLarge ? 413 : 400).body(java.util.Map.of(
                    "message", tooLarge ? "O envio excede o limite. " + limit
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
