
package com.scholarmba.controller;

import com.scholarmba.model.ReportCard;
import com.scholarmba.service.ReportCardService;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/report-cards")
@CrossOrigin("*")
public class ReportCardController {

    private final ReportCardService service;

    public ReportCardController(ReportCardService service) {
        this.service = service;
    }

    @GetMapping("/{studentId}")
    public ReportCard get(@PathVariable Long studentId) {
        return service.build(studentId);
    }
}
