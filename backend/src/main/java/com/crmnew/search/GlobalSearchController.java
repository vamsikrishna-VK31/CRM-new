package com.crmnew.search;

import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/search")
class GlobalSearchController {
    private final GlobalSearchService search;
    GlobalSearchController(GlobalSearchService search){this.search=search;}

    @GetMapping
    ResponseEntity<GlobalSearchService.Response> search(@RequestParam String q,Authentication actor){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(search.search(q,actor));
    }
}
