package com.crmnew.contacts;
import com.crmnew.staff.StaffOutcomeLedger;
import jakarta.validation.constraints.*;
import org.springframework.beans.factory.annotation.Autowired;
import java.time.LocalDate;
import java.util.Objects;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
@Service
public class ContactService {
 public record Input(@NotBlank @Size(max=180) String name,@Size(max=255) String company,@Email @Size(max=255) String email,@Size(max=255) String phone,@Size(max=255) String source,@Size(max=255) String priority,@Size(max=255) String assignee,@Size(max=255) String gstNumber,@Size(max=255) String address,@Size(max=255) String segment,@Min(1) @Max(5) Integer rating,Contact.Stage stage,@Size(max=4000) String notes,LocalDate followUp,Long version){}
 private final ContactRepository repo;
 @Autowired(required=false) private StaffOutcomeLedger outcomeLedger;
 public ContactService(ContactRepository repo){this.repo=repo;}
 public Page<Contact> list(Contact.Kind kind,int page,int size){if(page<0||size<1||size>100)throw new ResponseStatusException(HttpStatus.BAD_REQUEST);return repo.findByKind(kind,PageRequest.of(page,size,Sort.by("id").descending()));}
 public Contact get(Contact.Kind kind,long id){return repo.findByIdAndKind(id,kind).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));}
 @Transactional public Contact create(Contact.Kind kind,Input input){Contact c=new Contact();c.kind=kind;apply(c,input);
  var actor=org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
  if(actor!=null&&actor.isAuthenticated()&&!(actor instanceof org.springframework.security.authentication.AnonymousAuthenticationToken))
   c.createdBy=actor.getName();
  return repo.saveAndFlush(c);}
 @Transactional public Contact update(Contact.Kind kind,long id,Input input){
  Contact c=repo.lockByIdAndKind(id,kind).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
  if(!Objects.equals(c.version,input.version()))throw new ResponseStatusException(HttpStatus.CONFLICT,"Record changed; reload before editing");
  Contact.Stage before=c.stage;
  apply(c,input);
  Contact updated=repo.saveAndFlush(c);
  if(kind==Contact.Kind.LEAD && outcomeLedger!=null) outcomeLedger.recordLead(id,before,updated.stage);
  return updated;
 }
 @Transactional public void delete(Contact.Kind kind,long id){
  Contact contact=repo.lockByIdAndKind(id,kind).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
  if(kind==Contact.Kind.CUSTOMER && (repo.countLinkedSales(id)>0 || repo.countLinkedOrders(id)>0))
   throw new ResponseStatusException(HttpStatus.CONFLICT,"Customer has orders or posted sales and cannot be deleted");
  if(kind==Contact.Kind.LEAD && repo.countAssignments(id)>0)
   throw new ResponseStatusException(HttpStatus.CONFLICT,"Lead has employee assignment records and cannot be deleted");
  repo.delete(contact);
 }
 private void apply(Contact c,Input i){c.name=i.name().trim();c.company=i.company();c.email=i.email();c.phone=i.phone();c.source=i.source();c.priority=i.priority();c.assignee=i.assignee();c.gstNumber=i.gstNumber();c.address=i.address();c.segment=i.segment();c.rating=i.rating();c.notes=i.notes();c.followUp=i.followUp();c.stage=c.kind==Contact.Kind.LEAD?(i.stage()==null?Contact.Stage.NEW:i.stage()):null;}
}
