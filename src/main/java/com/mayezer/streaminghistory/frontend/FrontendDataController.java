package com.mayezer.streaminghistory.frontend;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.*;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import com.mayezer.streaminghistory.portability.*;

@RestController
@RequestMapping("/api/frontend/data")
public class FrontendDataController {
    public record Form(DataPreviews.Summary preview, PortableData.Scope scope, FrontendMovie.Csrf csrf) {}
    private final DataService data;
    public FrontendDataController(DataService data) { this.data = data; }
    @GetMapping
    Form form(HttpSession session, CsrfToken token) { return new Form(DataPreviews.current(session), data.scope(), csrf(token)); }
    @GetMapping("/export")
    ResponseEntity<byte[]> export() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON)
                .header("Content-Disposition", "attachment; filename=\"streaming-history-export-v2.json\"").body(data.export());
    }
    @PostMapping(value = "/restore/validate", consumes = "multipart/form-data")
    Form validate(@RequestParam MultipartFile file, HttpSession session, CsrfToken token) {
        return new Form(DataPreviews.validate(file, session), null, csrf(token));
    }
    @PostMapping(value = "/restore/confirm", consumes = "application/x-www-form-urlencoded")
    FrontendControls.Saved confirm(@RequestParam String previewToken, @RequestParam(defaultValue = "false") boolean confirmed,
            HttpSession session) {
        DataPreviews.restore(session, previewToken, confirmed, false, data);
        return new FrontendControls.Saved(true);
    }
    private static FrontendMovie.Csrf csrf(CsrfToken token) { return new FrontendMovie.Csrf(token.getHeaderName(), token.getToken()); }
}
