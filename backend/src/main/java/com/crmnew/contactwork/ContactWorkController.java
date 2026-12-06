package com.crmnew.contactwork;

import com.crmnew.contacts.Contact;
import jakarta.validation.Valid;
import java.security.Principal;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/{resource:leads|customers}")
class ContactWorkController {
    private final ContactWork work;
    ContactWorkController(ContactWork work){this.work=work;}
    private static Contact.Kind kind(String resource){return "leads".equals(resource)?Contact.Kind.LEAD:Contact.Kind.CUSTOMER;}

    @GetMapping("/{id}/communications")
    ResponseEntity<ContactWork.NotePage> notes(@PathVariable String resource,@PathVariable long id,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){
        return privateOk(work.notes(kind(resource),id,page,size));
    }

    @PostMapping("/{id}/communications") @ResponseStatus(HttpStatus.CREATED)
    ContactWork.Note note(@PathVariable String resource,@PathVariable long id,@Valid @RequestBody ContactWork.NoteInput input,Principal principal){
        return work.append(kind(resource),id,input,principal.getName());
    }

    @GetMapping("/{id}/tags")
    ResponseEntity<List<String>> tags(@PathVariable String resource,@PathVariable long id){
        return privateOk(work.tags(kind(resource),id));
    }

    @PostMapping("/{id}/tags")
    ResponseEntity<List<String>> addTag(@PathVariable String resource,@PathVariable long id,@Valid @RequestBody ContactWork.TagInput input){
        return privateOk(work.addTag(kind(resource),id,input));
    }

    @DeleteMapping("/{id}/tags/{tag}") @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeTag(@PathVariable String resource,@PathVariable long id,@PathVariable String tag){
        work.removeTag(kind(resource),id,tag);
    }

    @GetMapping("/filtered")
    ResponseEntity<ContactWork.FilterPage> filter(@PathVariable String resource,@RequestParam(required=false) String query,
            @RequestParam(required=false) String tag,@RequestParam(required=false) Contact.Stage stage,
            @RequestParam(required=false) String segment,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){
        return privateOk(work.filter(kind(resource),new ContactWork.Filter(query,tag,stage,segment),page,size));
    }

    @GetMapping("/views")
    ResponseEntity<List<ContactWork.View>> views(@PathVariable String resource,Principal principal){
        return privateOk(work.views(kind(resource),principal.getName()));
    }

    @PostMapping("/views") @ResponseStatus(HttpStatus.CREATED)
    ContactWork.View saveView(@PathVariable String resource,@Valid @RequestBody ContactWork.ViewInput input,Principal principal){
        return work.saveView(kind(resource),input,principal.getName());
    }

    @DeleteMapping("/views/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeView(@PathVariable String resource,@PathVariable long id,Principal principal){
        work.removeView(kind(resource),id,principal.getName());
    }

    private static <T> ResponseEntity<T> privateOk(T value){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
    }
}
