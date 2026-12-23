package com.mayezer.streaminghistory.recommendations;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.view.RedirectView;

import com.mayezer.streaminghistory.history.HistoryProblem;

@Controller
public class ModelController {
    private final ModelService models;
    public ModelController(ModelService models) { this.models = models; }

    @GetMapping("/recommendations/model")
    String status(Model model) {
        model.addAttribute("modelStatus", models.status());
        model.addAttribute("autoLearning", models.automaticStatus());
        return "recommendation-model";
    }

    @PostMapping("/recommendations/model/activate")
    RedirectView activate(@RequestParam MultipartFile artifact, @RequestParam MultipartFile checksum,
            @RequestParam(defaultValue = "false") boolean reviewed) {
        byte[] raw = read(artifact, RidgeModel.MAX_BYTES);
        String manifest = new String(read(checksum, 128), StandardCharsets.US_ASCII).strip();
        if (!manifest.matches("[0-9a-f]{64}  model\\.json")) {
            throw new HistoryProblem(422, "Checksum inválido. Selecione model.json.sha256 gerado junto ao modelo.");
        }
        models.activate(raw, manifest.substring(0, 64), reviewed);
        return redirect();
    }

    @PostMapping("/recommendations/model/deactivate")
    RedirectView deactivate() { models.deactivate(); return redirect(); }

    @PostMapping("/recommendations/model/automatic")
    RedirectView automatic() { models.enableAutomatic(); return redirect(); }

    private static byte[] read(MultipartFile file, int limit) {
        if (file.isEmpty() || file.getSize() > limit) throw new HistoryProblem(422, "Arquivo vazio ou excessivo. O modelo aceita até 10 MB e o checksum até 128 bytes.");
        try (var input = file.getInputStream()) {
            byte[] raw = input.readNBytes(limit + 1);
            if (raw.length > limit) throw new HistoryProblem(422, "Arquivo excessivo.");
            return raw;
        } catch (IOException failure) { throw new HistoryProblem(422, "Não foi possível ler o arquivo. Selecione novamente o modelo e seu checksum."); }
    }

    private static RedirectView redirect() {
        var view = new RedirectView("/recommendations/model", true);
        view.setStatusCode(HttpStatus.SEE_OTHER);
        return view;
    }
}
