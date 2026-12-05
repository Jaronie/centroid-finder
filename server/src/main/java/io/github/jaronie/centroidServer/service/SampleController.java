package io.github.jaronie.centroidServer.web;


import io.github.jaronie.centroidServer.service.SampleService;
import io.github.jaronie.centroidServer.web.dto.SampleResponse;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;


@RestController
public class SampleController {

    private final SampleService sampleService;

    public SampleController(SampleService sampleService) {
        this.sampleService = sampleService;
    }

    @GetMapping("/sample/{filename}")
    public SampleResponse sample(@PathVariable String filename,
                         @RequestParam int x,
                         @RequestParam int y) {
        return new SampleResponse(sampleService.colorAt(filename, x, y));
    }
}