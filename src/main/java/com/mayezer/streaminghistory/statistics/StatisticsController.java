package com.mayezer.streaminghistory.statistics;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;

import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.statistics.StatisticsData.Filter;

@Controller
public class StatisticsController {
    private final StatisticsService service;
    public StatisticsController(StatisticsService service) { this.service = service; }

    @GetMapping("/statistics")
    String statistics(@ModelAttribute("filter") Filter filter, BindingResult binding, Model model) {
        if (binding.hasErrors()) throw new HistoryProblem(400, "Período inválido: confira as datas.");
        model.addAttribute("report", service.report(filter));
        return "statistics";
    }
}
