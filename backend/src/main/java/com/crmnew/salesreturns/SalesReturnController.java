package com.crmnew.salesreturns;

import jakarta.validation.Valid;
import java.security.Principal;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/sales-returns")
public class SalesReturnController {
    private final SalesReturnService service;
    public SalesReturnController(SalesReturnService service){this.service=service;}

    @GetMapping
    public SalesReturnService.PageView list(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){
        return service.list(page,size);
    }

    @GetMapping("/{id}")
    public SalesReturnService.ReturnView detail(@PathVariable long id){return service.get(id);}

    @GetMapping("/options/{saleId}")
    public SalesReturnService.ReturnOptions options(@PathVariable long saleId,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size,
            @RequestParam(defaultValue="false") boolean includeNonSellable){
        return service.options(saleId,page,size,includeNonSellable);
    }

    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    public SalesReturnService.ReturnView post(@Valid @RequestBody SalesReturnService.PostReturn request,Principal actor){
        return service.post(request,actor.getName());
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ProblemDetail business(ResponseStatusException e){
        return ProblemDetail.forStatusAndDetail(e.getStatusCode(),e.getReason()==null?"Unable to record the sales return.":e.getReason());
    }
    @ExceptionHandler({MethodArgumentNotValidException.class,HttpMessageNotReadableException.class,MethodArgumentTypeMismatchException.class})
    public ProblemDetail invalid(){
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,"Check the posted sale ID, quantity, reference and reason.");
    }
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ProblemDetail conflict(){
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,"The return conflicts with an existing record. Refresh before retrying.");
    }
}
