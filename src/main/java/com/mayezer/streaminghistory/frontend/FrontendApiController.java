package com.mayezer.streaminghistory.frontend;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.validation.BindingResult;

import com.mayezer.streaminghistory.history.HistoryData.Filter;
import com.mayezer.streaminghistory.history.HistoryProblem;

@RestController
public class FrontendApiController {
    private final FrontendService service;
    public FrontendApiController(FrontendService service) { this.service = service; }

    @GetMapping("/api/frontend/overview")
    FrontendOverview overview() { return service.overview(); }

    @GetMapping("/api/frontend/history")
    FrontendHistory history(@ModelAttribute Filter filter, BindingResult binding) {
        if (binding.hasErrors()) throw new HistoryProblem(400, "Filtros inválidos: confira datas e números.");
        return service.history(filter);
    }

    @GetMapping("/api/frontend/statistics")
    FrontendStatistics statistics(@ModelAttribute com.mayezer.streaminghistory.statistics.StatisticsData.Filter filter,
            BindingResult binding) {
        if (binding.hasErrors()) throw new HistoryProblem(400, "Período inválido: confira as datas.");
        return service.statistics(filter);
    }
}
