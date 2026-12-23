package com.mayezer.streaminghistory.history;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.MissingServletRequestParameterException;

import jakarta.servlet.http.HttpServletResponse;

import org.springframework.web.multipart.support.MissingServletRequestPartException;
import com.mayezer.streaminghistory.portability.DataController;
import com.mayezer.streaminghistory.ratings.RatingController;
import com.mayezer.streaminghistory.catalog.CatalogController;
import com.mayezer.streaminghistory.imports.ImportController;
import com.mayezer.streaminghistory.imports.ReconciliationController;
import com.mayezer.streaminghistory.recommendations.CandidateController;
import com.mayezer.streaminghistory.recommendations.TrainingController;
import com.mayezer.streaminghistory.recommendations.ModelController;
import com.mayezer.streaminghistory.statistics.StatisticsController;

@ControllerAdvice(assignableTypes = {HistoryController.class, RatingController.class, CatalogController.class, ImportController.class, ReconciliationController.class, CandidateController.class, TrainingController.class, ModelController.class, DataController.class, StatisticsController.class})
public class HistoryErrorHandler {
    private static final Logger LOG = LoggerFactory.getLogger(HistoryErrorHandler.class);

    @ExceptionHandler(HistoryProblem.class)
    String problem(HistoryProblem problem, Model model, HttpServletResponse response) {
        return error(problem.status(), problem.getMessage(), model, response);
    }

    @ExceptionHandler({MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class,
            MissingServletRequestPartException.class})
    String malformed(Exception exception, Model model, HttpServletResponse response) {
        return error(400, "Entrada inválida. Confira os campos e tente novamente.", model, response);
    }

    @ExceptionHandler(DataAccessException.class)
    String database(DataAccessException exception, Model model, HttpServletResponse response) {
        return error(503, "Não foi possível acessar o banco. Confira o serviço e tente novamente.", model, response);
    }

    @ExceptionHandler(Exception.class)
    String unexpected(Exception exception, Model model, HttpServletResponse response) {
        return error(500, "Não foi possível concluir a operação. Use a referência abaixo para investigar.", model, response);
    }

    private String error(int status, String message, Model model, HttpServletResponse response) {
        String correlationId = UUID.randomUUID().toString();
        if (status >= 500) LOG.error("Falha no histórico; referência {}", correlationId);
        response.setStatus(status);
        model.addAttribute("message", message);
        model.addAttribute("correlationId", correlationId);
        return "history-error";
    }
}
