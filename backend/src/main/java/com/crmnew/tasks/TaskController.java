package com.crmnew.tasks;

import jakarta.validation.Valid;
import java.security.Principal;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/tasks")
class TaskController {
    private final TaskService service;
    TaskController(TaskService service){this.service=service;}

    @GetMapping
    ResponseEntity<TaskService.Result> list(@RequestParam(defaultValue="OPEN") TaskService.Filter state,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.list(state,page,size));
    }
    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    TaskService.Row create(@Valid @RequestBody TaskService.Create input,Principal actor){return service.create(input,actor.getName());}
    @PatchMapping("/{id}/status")
    TaskService.Row status(@PathVariable long id,@Valid @RequestBody TaskService.Status input){return service.status(id,input);}
    @ExceptionHandler(OptimisticLockingFailureException.class)
    void conflict(){throw new ResponseStatusException(HttpStatus.CONFLICT,"Task has changed; refresh before retrying");}
}
