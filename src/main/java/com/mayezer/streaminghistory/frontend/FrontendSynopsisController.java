package com.mayezer.streaminghistory.frontend;

import org.springframework.web.bind.annotation.*;
import com.mayezer.streaminghistory.media.SynopsisService;

@RestController
@RequestMapping("/api/frontend/synopses")
public class FrontendSynopsisController {
    private final SynopsisService synopses;
    public FrontendSynopsisController(SynopsisService synopses) { this.synopses = synopses; }
    @GetMapping("/{id}")
    SynopsisService.View local(@PathVariable String id) { return synopses.local(id); }
}
