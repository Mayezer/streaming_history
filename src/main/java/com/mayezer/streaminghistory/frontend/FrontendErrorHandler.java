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

@RestControllerAdvice(assignableTypes = {FrontendTrailerController.class, FrontendSynopsisController.class,
        FrontendPosterController.class, FrontendApiController.class, FrontendMovieController.class,
        FrontendAssessmentController.class, FrontendCatalogController.class, FrontendImportController.class,
        FrontendControlController.class, FrontendDataController.class})
public class FrontendErrorHandler {
    private static final Logger LOG = LoggerFactory.getLogger(FrontendErrorHandler.class);
    record Error(String message, String reference, List<FrontendHistory.ReactionOption> reactions) {}

    @ExceptionHandler(HistoryProblem.class)
    ResponseEntity<Error> problem(HistoryProblem problem) { return error(problem.status(), problem.getMessage()); }

    @ExceptionHandler({org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,
            org.springframework.web.bind.MissingServletRequestParameterException.class,
            org.springframework.web.multipart.support.MissingServletRequestPartException.class})
    ResponseEntity<Error> binding(Exception failure) { return error(400, "Parâmetros inválidos: confira os campos e o endereço."); }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<Error> database(DataAccessException failure) {
        return error(503, "Não foi possível acessar o banco. Confira o serviço e tente novamente.");
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Error> unexpected(Exception failure) {
        return error(500, "Não foi possível concluir a solicitação. Confira os dados antes de tentar novamente.");
    }

    private ResponseEntity<Error> error(int status, String message) {
        String reference = UUID.randomUUID().toString();
        if (status >= 500) LOG.error("Falha na solicitação da interface; referência {}", reference);
        return ResponseEntity.status(status).body(new Error(message, reference, FrontendHistory.reactionOptions()));
    }
}
