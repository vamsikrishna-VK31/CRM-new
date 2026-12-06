package com.crmnew.contactwork;

import com.crmnew.contacts.Contact;
import com.crmnew.contacts.ContactRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class ContactWork {
    record NoteInput(@NotNull Communication.Channel channel,@NotBlank @Size(max=2000) String body) {}
    record Note(Long id,Communication.Channel channel,String body,Instant recordedAt,String recordedBy) {}
    record NotePage(List<Note> entries,int page,int size,boolean hasNext) {}
    record TagInput(@NotBlank @Size(max=40) String tag) {}
    record Filter(String query,String tag,Contact.Stage stage,String segment) {}
    record FilterPage(List<Contact> content,long totalElements,int page,int size) {}
    record ViewInput(@NotBlank @Size(max=80) String name,@Size(max=80) String query,@Size(max=40) String tag,
                     Contact.Stage stage,@Size(max=80) String segment) {}
    record View(Long id,String name,Filter filter) {}
    private final EntityManager db;
    private final ContactRepository contacts;

    ContactWork(EntityManager db,ContactRepository contacts){this.db=db;this.contacts=contacts;}

    @Transactional(readOnly=true)
    NotePage notes(Contact.Kind kind,long id,int page,int size){
        contact(kind,id,false);validatePage(page,size);
        var rows=db.createQuery("""
            select n from Communication n where n.contactId=:id order by n.recordedAt desc,n.id desc
            """,Communication.class).setParameter("id",id).setFirstResult(page*size).setMaxResults(size+1).getResultList();
        return new NotePage(rows.stream().limit(size).map(ContactWork::note).toList(),page,size,rows.size()>size&&page<10000);
    }

    @Transactional
    Note append(Contact.Kind kind,long id,NoteInput input,String actor){
        Contact contact=contact(kind,id,true);
        Communication n=new Communication();
        n.contact=contact;n.contactId=id;n.body=input.body().strip();n.channel=input.channel();
        n.recordedAt=Instant.now();n.recordedBy=actor;
        db.persist(n);db.flush();return note(n);
    }

    @Transactional(readOnly=true)
    List<String> tags(Contact.Kind kind,long id){
        contact(kind,id,false);return tags(id);
    }

    @Transactional
    List<String> addTag(Contact.Kind kind,long id,TagInput input){
        Contact contact=contact(kind,id,true);
        String tag=normalizeTag(input.tag());
        var existing=tags(id);
        if(existing.contains(tag))return existing;
        if(existing.size()>=30)throw new ResponseStatusException(HttpStatus.CONFLICT,"Maximum 30 tags per contact");
        ContactTag row=new ContactTag();row.contact=contact;row.contactId=id;row.tag=tag;
        db.persist(row);db.flush();return tags(id);
    }

    @Transactional
    void removeTag(Contact.Kind kind,long id,String input){
        contact(kind,id,true);
        db.createQuery("delete from ContactTag t where t.contactId=:id and t.tag=:tag")
            .setParameter("id",id).setParameter("tag",normalizeTag(input)).executeUpdate();
    }

    @Transactional(readOnly=true)
    FilterPage filter(Contact.Kind kind,Filter input,int page,int size){
        validatePage(page,size);
        Filter filter=normalized(kind,input);
        StringBuilder where=new StringBuilder(" from Contact c where c.kind=:kind");
        Map<String,Object> params=new LinkedHashMap<>();params.put("kind",kind);
        if(filter.query()!=null){
            where.append(" and (lower(c.name) like :query escape '!' or lower(c.company) like :query escape '!')");
            params.put("query","%"+escapeLike(filter.query().toLowerCase(Locale.ROOT))+"%");
        }
        if(filter.tag()!=null){
            where.append(" and exists(select t.id from ContactTag t where t.contactId=c.id and t.tag=:tag)");
            params.put("tag",filter.tag());
        }
        if(filter.stage()!=null){where.append(" and c.stage=:stage");params.put("stage",filter.stage());}
        if(filter.segment()!=null){where.append(" and lower(trim(c.segment))=:segment");params.put("segment",filter.segment().toLowerCase(Locale.ROOT));}
        TypedQuery<Contact> rows=db.createQuery("select c"+where+" order by c.id desc",Contact.class);
        TypedQuery<Long> count=db.createQuery("select count(c)"+where,Long.class);
        params.forEach((name,value)->{rows.setParameter(name,value);count.setParameter(name,value);});
        return new FilterPage(rows.setFirstResult(page*size).setMaxResults(size).getResultList(),count.getSingleResult(),page,size);
    }

    @Transactional(readOnly=true)
    List<View> views(Contact.Kind kind,String actor){
        return ownViews(kind,actor).stream().map(ContactWork::view).toList();
    }

    @Transactional
    View saveView(Contact.Kind kind,ViewInput input,String actor){
        Filter f=normalized(kind,new Filter(input.query(),input.tag(),input.stage(),input.segment()));
        String name=input.name().strip();
        String key=checked(name.toLowerCase(Locale.ROOT),80);
        var existing=ownViews(kind,actor);
        if(existing.stream().anyMatch(v->v.nameKey.equals(key)))throw new ResponseStatusException(HttpStatus.CONFLICT,"A saved view already uses that name");
        if(existing.size()>=50)throw new ResponseStatusException(HttpStatus.CONFLICT,"Maximum 50 saved views per directory");
        SavedContactView v=new SavedContactView();
        v.owner=actor;v.kind=kind;v.name=name;v.nameKey=key;v.searchText=f.query();v.tag=f.tag();v.stage=f.stage();v.segment=f.segment();
        db.persist(v);db.flush();return view(v);
    }

    @Transactional
    void removeView(Contact.Kind kind,long id,String actor){
        int removed=db.createQuery("delete from SavedContactView v where v.id=:id and v.kind=:kind and v.owner=:owner")
            .setParameter("id",id).setParameter("kind",kind).setParameter("owner",actor).executeUpdate();
        if(removed==0)throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    private List<SavedContactView> ownViews(Contact.Kind kind,String actor){
        return db.createQuery("select v from SavedContactView v where v.kind=:kind and v.owner=:owner order by v.nameKey,v.id",SavedContactView.class)
            .setParameter("kind",kind).setParameter("owner",actor).setMaxResults(51).getResultList();
    }

    private List<String> tags(long id){
        return db.createQuery("select t.tag from ContactTag t where t.contactId=:id order by t.tag",String.class)
            .setParameter("id",id).setMaxResults(30).getResultList();
    }

    private Contact contact(Contact.Kind kind,long id,boolean lock){
        return (lock?contacts.lockByIdAndKind(id,kind):contacts.findByIdAndKind(id,kind))
            .orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private static Filter normalized(Contact.Kind kind,Filter f){
        String query=checked(f.query(),80),tag=checked(f.tag(),40),segment=checked(f.segment(),80);
        if((kind==Contact.Kind.LEAD&&segment!=null)||(kind==Contact.Kind.CUSTOMER&&f.stage()!=null)){
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Filter does not apply to this directory");
        }
        return new Filter(query,tag==null?null:normalizeTag(tag),f.stage(),segment);
    }

    private static String normalizeTag(String input){
        String normalized=input.strip().replaceAll("\\s+"," ").toLowerCase(Locale.ROOT);
        if(normalized.length()>40||!normalized.matches("[\\p{L}\\p{N}][\\p{L}\\p{N} _-]*")){
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Tags use letters, numbers, spaces, underscores and hyphens");
        }
        return normalized;
    }

    private static String checked(String input,int max){
        if(input==null||input.isBlank())return null;
        String trimmed=input.strip();
        if(trimmed.length()>max)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Filter is too long");
        return trimmed;
    }

    private static String escapeLike(String value){return value.replace("!","!!").replace("%","!%").replace("_","!_");}
    private static void validatePage(int page,int size){
        if(page<0||page>10000||size<1||size>100)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid page");
    }
    private static Note note(Communication n){return new Note(n.id,n.channel,n.body,n.recordedAt,n.recordedBy);}
    private static View view(SavedContactView v){return new View(v.id,v.name,new Filter(v.searchText,v.tag,v.stage,v.segment));}
}
