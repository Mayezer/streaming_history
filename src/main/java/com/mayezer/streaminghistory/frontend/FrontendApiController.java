package com.mayezer.streaminghistory.frontend;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class FrontendApiController {
    private final FrontendService service;
    public FrontendApiController(FrontendService service) { this.service = service; }

    @GetMapping("/api/frontend/overview")
    FrontendOverview overview() { return service.overview(); }
}
