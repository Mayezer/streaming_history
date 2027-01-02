package com.mayezer.streaminghistory.frontend;

import org.springframework.web.bind.annotation.*;
import com.mayezer.streaminghistory.media.TrailerService;

@RestController
@RequestMapping("/api/frontend/trailers")
public class FrontendTrailerController {
    private final TrailerService trailers;
    public FrontendTrailerController(TrailerService trailers) { this.trailers = trailers; }
    @GetMapping("/{id}")
    TrailerService.View local(@PathVariable String id) { return trailers.local(id); }
}
