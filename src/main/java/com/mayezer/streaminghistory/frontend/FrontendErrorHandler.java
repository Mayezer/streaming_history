package com.mayezer.streaminghistory.frontend;

import java.util.UUID;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.mayezer.streaminghistory.history.HistoryProblem;

@RestControllerAdvice(assignableTypes = FrontendApiController.class)
public class FrontendErrorHandler {
    private static final Logger LOG = LoggerFactory.getLogger(FrontendErrorHandler.class);
    record Error(String message, String reference, List<FrontendHistory.ReactionOption> reactions) {}

    @ExceptionHandler(HistoryProblem.class)
    ResponseEntity<Error> problem(HistoryProblem problem) { return error(problem.status(), problem.getMessage()); }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<Error> database(DataAccessException failure) {
        return error(503, "Não foi possível acessar o banco. Confira o serviço e tente novamente.");
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Error> unexpected(Exception failure) {
        return error(500, "Não foi possível carregar os dados. Tente novamente.");
    }

    private ResponseEntity<Error> error(int status, String message) {
        String reference = UUID.randomUUID().toString();
        if (status >= 500) LOG.error("Falha na leitura da interface; referência {}", reference);
        return ResponseEntity.status(status).body(new Error(message, reference, FrontendHistory.reactionOptions()));
    }
}
