package com.crmnew.contacts;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.Optional;
import org.springframework.web.server.ResponseStatusException;
class ContactServiceTest {
 @Test void rejectsStaleUpdate(){ContactRepository repo=mock(ContactRepository.class);Contact record=new Contact();record.id=1L;record.version=2L;record.kind=Contact.Kind.LEAD;when(repo.lockByIdAndKind(1L,Contact.Kind.LEAD)).thenReturn(Optional.of(record));ContactService service=new ContactService(repo);var input=new ContactService.Input("Lead",null,null,null,null,null,null,null,null,null,null,Contact.Stage.NEW,null,null,1L);assertEquals(409,assertThrows(ResponseStatusException.class,()->service.update(Contact.Kind.LEAD,1L,input)).getStatusCode().value());verify(repo,never()).saveAndFlush(any());}
 @Test void defaultsLeadStage(){ContactRepository repo=mock(ContactRepository.class);when(repo.saveAndFlush(any(Contact.class))).thenAnswer(i->i.getArgument(0));var input=new ContactService.Input("  Example  ",null,null,null,null,null,null,null,null,null,null,null,null,null,null);Contact c=new ContactService(repo).create(Contact.Kind.LEAD,input);assertEquals(Contact.Stage.NEW,c.stage);assertEquals("Example",c.name);}
}
