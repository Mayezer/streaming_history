package com.mayezer.streaminghistory.frontend;

import java.util.Map;
import java.util.UUID;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Supplies a safe recovery address for servlet errors without a second HTML interface. */
@RestController
public class ApplicationErrorController implements ErrorController {
    @RequestMapping("/error")
    ResponseEntity<Map<String, String>> error(HttpServletRequest request) {
        Object value = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        int status = value instanceof Integer code && code >= 400 && code <= 599 ? code : 500;
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(Map.of(
                "message", status == 404 ? "Página não encontrada. Abra a interface atual para continuar."
                        : "Não foi possível concluir a solicitação. Confira os dados antes de tentar novamente.",
                "url", "/app/", "reference", UUID.randomUUID().toString()));
    }
}
