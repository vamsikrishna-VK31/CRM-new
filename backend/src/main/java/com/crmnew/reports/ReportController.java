package com.crmnew.reports;

import java.time.LocalDate;
import java.util.Locale;
import java.util.Set;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/reports")
public class ReportController {
    private static final Set<String> EMPLOYEE_ROLES=Set.of("SCOPE_super_admin","SCOPE_business_owner","SCOPE_manager");
    private final ReportService service;
    ReportController(ReportService service){this.service=service;}

    @GetMapping("/{kind}")
    public ResponseEntity<ReportService.Report> page(@PathVariable String kind,
        @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
        @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate to,
        @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size,Authentication actor) {
        authorize(kind,actor);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.page(kind,from,to,page,size));
    }

    @GetMapping("/{kind}/export")
    public ResponseEntity<byte[]> export(@PathVariable String kind,
        @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
        @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate to,
        @RequestParam(defaultValue="csv") String format,Authentication actor) {
        authorize(kind,actor);
        ReportFiles.Format type;
        try { type=ReportFiles.Format.valueOf(format.toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException e){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Use CSV, XLSX, or PDF");}
        byte[] file=ReportFiles.encode(service.export(kind,from,to),type);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .contentType(MediaType.parseMediaType(type.contentType))
            .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(kind.toLowerCase(Locale.ROOT)+"."+type.name().toLowerCase(Locale.ROOT)).build().toString())
            .body(file);
    }
    private static void authorize(String kind,Authentication actor){
        if("employees".equalsIgnoreCase(kind)
            && (actor==null || actor.getAuthorities().stream().noneMatch(a->EMPLOYEE_ROLES.contains(a.getAuthority()))))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }
}
