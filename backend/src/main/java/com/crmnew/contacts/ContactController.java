package com.crmnew.contacts;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/{resource:leads|customers}")
public class ContactController {
 private final ContactService service;
 public ContactController(ContactService service){this.service=service;}
 private Contact.Kind kind(String resource){return "leads".equals(resource)?Contact.Kind.LEAD:Contact.Kind.CUSTOMER;}
 @GetMapping public Page<Contact> list(@PathVariable String resource,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){return service.list(kind(resource),page,size);}
 @GetMapping("/{id}") public Contact get(@PathVariable String resource,@PathVariable long id){return service.get(kind(resource),id);}
 @PostMapping @ResponseStatus(HttpStatus.CREATED) public Contact create(@PathVariable String resource,@Valid @RequestBody ContactService.Input input){return service.create(kind(resource),input);}
 @PutMapping("/{id}") public Contact update(@PathVariable String resource,@PathVariable long id,@Valid @RequestBody ContactService.Input input){return service.update(kind(resource),id,input);}
 @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) public void delete(@PathVariable String resource,@PathVariable long id){service.delete(kind(resource),id);}
}
