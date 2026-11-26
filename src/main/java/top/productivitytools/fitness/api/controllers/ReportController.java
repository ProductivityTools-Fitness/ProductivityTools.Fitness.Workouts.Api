package top.productivitytools.fitness.api.controllers;

import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import top.productivitytools.fitness.api.dto.responses.TrainingReportDto;
import top.productivitytools.fitness.api.services.TrainingReportService;

@RestController
@RequestMapping("/api/reports")
@RequiredArgsConstructor
public class ReportController {

    private final TrainingReportService trainingReportService;

    @GetMapping("/training")
    public TrainingReportDto getTrainingReport(@RequestParam(defaultValue = "90") int days) {
        return trainingReportService.buildReport(days);
    }

    @GetMapping(value = "/training/markdown", produces = "text/markdown;charset=UTF-8")
    public String getTrainingReportMarkdown(@RequestParam(defaultValue = "90") int days) {
        return trainingReportService.buildReport(days).aiMarkdown();
    }
}
