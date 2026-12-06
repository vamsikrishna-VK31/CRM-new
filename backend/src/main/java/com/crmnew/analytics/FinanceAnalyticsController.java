package com.crmnew.analytics;

import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/analytics")
class FinanceAnalyticsController {
    private final FinanceAnalyticsService analytics;
    FinanceAnalyticsController(FinanceAnalyticsService analytics){this.analytics=analytics;}

    @GetMapping
    ResponseEntity<FinanceAnalyticsService.Overview> view(@RequestParam(defaultValue="30") int days){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(analytics.view(days));
    }
}
