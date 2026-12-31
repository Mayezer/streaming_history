package com.mayezer.streaminghistory.frontend;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import com.mayezer.streaminghistory.media.PosterService;

@RestController
@RequestMapping("/api/frontend/posters")
public class FrontendPosterController {
    record Form(PosterService.View poster, FrontendMovie.Csrf csrf) {}
    private final PosterService posters;
    public FrontendPosterController(PosterService posters) { this.posters = posters; }
    @GetMapping("/{id}")
    Form local(@PathVariable String id, CsrfToken token) { return form(posters.local(id), token); }
    @PostMapping("/{id}/refresh")
    Form refresh(@PathVariable String id, CsrfToken token) { return form(posters.refresh(id), token); }
    @GetMapping("/assets/{checksum}")
    ResponseEntity<byte[]> image(@PathVariable String checksum) {
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).body(posters.read(checksum));
    }
    private Form form(PosterService.View view, CsrfToken token) {
        return new Form(view, new FrontendMovie.Csrf(token.getHeaderName(), token.getToken()));
    }
}
