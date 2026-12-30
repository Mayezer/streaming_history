package com.mayezer.streaminghistory.frontend;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.*;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.recommendations.*;

@RestController
@RequestMapping("/api/frontend/recommendations")
public class FrontendControlController {
    private final FrontendControlService forms;
    private final ModelService models;
    private final TrainingService training;
    private final GenrePreferenceService preferences;
    public FrontendControlController(FrontendControlService forms, ModelService models, TrainingService training, GenrePreferenceService preferences) {
        this.forms = forms; this.models = models; this.training = training; this.preferences = preferences;
    }
    @GetMapping("/model")
    FrontendControls.ModelForm model(CsrfToken token) { return forms.model(csrf(token)); }
    @GetMapping("/training")
    FrontendControls.Training training(CsrfToken token) { return forms.training(csrf(token)); }
    @GetMapping("/comparison")
    FrontendControls.Comparison comparison() { return forms.comparison(); }
    @PostMapping(value = "/model/preferences", consumes = "application/x-www-form-urlencoded")
    FrontendControls.Saved preferences(@RequestParam(required = false) java.util.List<String> genres,
            @RequestParam(required = false) Long revision) {
        preferences.save(genres == null ? java.util.List.of() : genres, revision);
        return new FrontendControls.Saved(true);
    }
    @PostMapping(value = "/model/automatic", consumes = "application/x-www-form-urlencoded")
    FrontendControls.Saved automatic(@RequestParam(defaultValue = "false") boolean confirmed) {
        confirm(confirmed, "Confirme o uso das suas notas no aprendizado automático local.");
        models.enableAutomatic(); return new FrontendControls.Saved(true);
    }
    @PostMapping(value = "/model/deactivate", consumes = "application/x-www-form-urlencoded")
    FrontendControls.Saved deactivate(@RequestParam(defaultValue = "false") boolean confirmed) {
        confirm(confirmed, "Confirme a desativação do modelo e do aprendizado automático.");
        models.deactivate(); return new FrontendControls.Saved(true);
    }
    @PostMapping(value = "/model/activate", consumes = "multipart/form-data")
    FrontendControls.Saved activate(@RequestParam MultipartFile artifact, @RequestParam MultipartFile checksum,
            @RequestParam(defaultValue = "false") boolean reviewed) {
        confirm(reviewed, "Confirme a revisão dos dados, das métricas e das limitações antes de ativar.");
        byte[] raw = read(artifact, 10_000_000);
        String manifest = new String(read(checksum, 128), StandardCharsets.US_ASCII).strip();
        if (!manifest.matches("[0-9a-f]{64}  model\\.json"))
            throw new HistoryProblem(422, "Checksum inválido. Selecione model.json.sha256 gerado junto ao modelo.");
        models.activate(raw, manifest.substring(0, 64), reviewed); return new FrontendControls.Saved(true);
    }
    @PostMapping(value = "/training/snapshot", consumes = "application/x-www-form-urlencoded")
    ResponseEntity<TrainingDataset.Dataset> snapshot() {
        var data = training.snapshot();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON)
                .header("Content-Disposition", "attachment; filename=\"recommender-dataset-" + data.snapshotSha256() + ".json\"").body(data);
    }
    private static void confirm(boolean value, String message) { if (!value) throw new HistoryProblem(422, message); }
    private static byte[] read(MultipartFile file, int limit) {
        if (file.isEmpty() || file.getSize() > limit) throw new HistoryProblem(422, "Arquivo vazio ou excessivo. O modelo aceita até 10 MB e o checksum até 128 bytes.");
        try (var input = file.getInputStream()) {
            byte[] bytes = input.readNBytes(limit + 1);
            if (bytes.length > limit) throw new HistoryProblem(422, "Arquivo excessivo.");
            return bytes;
        } catch (IOException failure) { throw new HistoryProblem(422, "Não foi possível ler o arquivo. Selecione novamente o modelo e seu checksum."); }
    }
    private static FrontendMovie.Csrf csrf(CsrfToken token) { return new FrontendMovie.Csrf(token.getHeaderName(), token.getToken()); }
}
