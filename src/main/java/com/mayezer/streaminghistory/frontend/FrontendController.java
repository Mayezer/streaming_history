package com.mayezer.streaminghistory.frontend;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class FrontendController {
    @GetMapping({"/app", "/app/{*path}"})
    String application() { return "forward:/ui/index.html"; }
}
