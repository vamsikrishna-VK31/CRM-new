package com.crmnew.expenses;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class ExpenseServiceTest {
 @Test void rejectsNegativeAmount(){var repo=mock(ExpenseRepository.class);var service=new ExpenseService(repo);assertThrows(ResponseStatusException.class,()->service.create(new ExpenseService.Input("E1",Expense.Category.RENT,new BigDecimal("-1"),LocalDate.now(),"Rent"),"admin"));verify(repo,never()).saveAndFlush(any());}
 @Test void recordsActorAndAmount(){var repo=mock(ExpenseRepository.class);when(repo.saveAndFlush(any(Expense.class))).thenAnswer(i->i.getArgument(0));var e=new ExpenseService(repo).create(new ExpenseService.Input(" E1 ",Expense.Category.RENT,new BigDecimal("12.50"),LocalDate.of(2020,1,1),"Rent"),"admin");assertEquals("E1",e.reference);assertEquals("admin",e.recordedBy);assertEquals(new BigDecimal("12.50"),e.amount);}
}
