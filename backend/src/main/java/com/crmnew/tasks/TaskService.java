package com.crmnew.tasks;

import com.crmnew.contacts.ContactRepository;
import jakarta.validation.constraints.*;
import java.time.*;
import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class TaskService {
    enum Filter { ALL,OPEN,COMPLETED,OVERDUE }
    private static final ZoneId BUSINESS_ZONE=ZoneId.of("Asia/Kolkata");
    private final TaskRepository tasks;
    private final ContactRepository contacts;

    record Create(@NotBlank @Size(max=180) String title,@NotNull LocalDate dueDate,@Size(max=2000) String notes,
                  @Positive Long contactId) {}
    record Status(@NotNull Boolean completed,@NotNull @PositiveOrZero Long version) {}
    public record Row(Long id,Long version,String title,String notes,Long contactId,String contactName,LocalDate dueDate,
               String state,boolean overdue,Instant completedAt,Instant createdAt,String createdBy) {}
    public record Result(List<Row> rows,int page,int size,boolean hasNext) {}

    TaskService(TaskRepository tasks, ContactRepository contacts) {this.tasks=tasks;this.contacts=contacts;}

    @Transactional(readOnly=true)
    public Result list(Filter filter,int page,int size){
        if(page<0||page>10000||size<1||size>100)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid task page");
        Pageable p=PageRequest.of(page,size,Sort.by(Sort.Order.asc("dueDate"),Sort.Order.desc("id")));
        LocalDate today=LocalDate.now(BUSINESS_ZONE);
        Slice<CrmTask> matches=switch(filter){
            case ALL -> tasks.findAllBy(p);
            case OPEN -> tasks.findByState(CrmTask.State.OPEN,p);
            case COMPLETED -> tasks.findByState(CrmTask.State.COMPLETED,p);
            case OVERDUE -> tasks.findByStateAndDueDateBefore(CrmTask.State.OPEN,today,p);
        };
        return new Result(matches.stream().map(task->row(task,today)).toList(),page,size,matches.hasNext());
    }

    @Transactional
    public Row create(Create input,String actor){
        if(input.dueDate.getYear()<1900||input.dueDate.getYear()>2100)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid due date");
        CrmTask task=new CrmTask();
        task.title=input.title.strip(); task.dueDate=input.dueDate;
        task.notes=input.notes==null||input.notes.isBlank()?null:input.notes.strip();
        if(input.contactId!=null){
            var contact=contacts.findById(input.contactId).orElseThrow(()->new ResponseStatusException(HttpStatus.BAD_REQUEST,"Contact not found"));
            task.contactId=contact.id;task.contactName=contact.name;
        }
        task.state=CrmTask.State.OPEN;task.createdAt=Instant.now();task.createdBy=actor;
        return row(tasks.saveAndFlush(task),LocalDate.now(BUSINESS_ZONE));
    }

    @Transactional
    public Row status(long id,Status input){
        CrmTask task=tasks.findById(id).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"Task not found"));
        if(!Objects.equals(task.version,input.version))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Task has changed; refresh before retrying");
        var next=Boolean.TRUE.equals(input.completed)?CrmTask.State.COMPLETED:CrmTask.State.OPEN;
        if(task.state!=next){
            task.state=next;task.completedAt=next==CrmTask.State.COMPLETED?Instant.now():null;
            task=tasks.saveAndFlush(task);
        }
        return row(task,LocalDate.now(BUSINESS_ZONE));
    }

    private static Row row(CrmTask t,LocalDate today){
        boolean late=t.state==CrmTask.State.OPEN&&t.dueDate.isBefore(today);
        return new Row(t.id,t.version,t.title,t.notes,t.contactId,t.contactName,t.dueDate,t.state.name(),late,t.completedAt,t.createdAt,t.createdBy);
    }
}
