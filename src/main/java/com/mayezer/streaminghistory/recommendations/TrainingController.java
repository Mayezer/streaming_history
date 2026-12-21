package com.mayezer.streaminghistory.recommendations;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;

@Controller
public class TrainingController {
    private final TrainingService training;
    public TrainingController(TrainingService training) { this.training = training; }

    @GetMapping("/recommendations/training")
    String coverage(Model model) {
        model.addAttribute("dataset", training.snapshot());
        return "training";
    }

    @PostMapping("/recommendations/training/snapshot")
    ResponseEntity<TrainingDataset.Dataset> download() {
        var dataset = training.snapshot();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("Content-Disposition", "attachment; filename=\"recommender-dataset-" + dataset.snapshotSha256() + ".json\"")
                .contentType(MediaType.APPLICATION_JSON).body(dataset);
    }
}
