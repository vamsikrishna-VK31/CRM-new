package com.crmnew.expenses;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.Map;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
@Service
public class ExpenseService {
 public record Input(@NotBlank @Size(max=80) String reference,@NotNull Expense.Category category,@NotNull @DecimalMin("0.01") @Digits(integer=17,fraction=2) BigDecimal amount,@NotNull LocalDate expenseDate,@NotBlank @Size(max=500) String description){}
 private final ExpenseRepository repository;
 public ExpenseService(ExpenseRepository repository){this.repository=repository;}
 @Transactional public Expense create(Input input,String actor){
 if(input.amount()==null||input.amount().signum()<=0||input.amount().scale()>2||input.expenseDate()==null||input.expenseDate().isAfter(LocalDate.now(ZoneId.of("Asia/Kolkata"))))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid amount or expense date");
 Expense e=new Expense();e.reference=input.reference().trim();e.category=input.category();e.amount=input.amount().setScale(2);e.expenseDate=input.expenseDate();e.description=input.description().trim();e.recordedAt=Instant.now();e.recordedBy=actor;return repository.saveAndFlush(e);
 }
 @Transactional(readOnly=true) public Page<Expense> list(int page,int size){if(page<0||size<1||size>100)throw new ResponseStatusException(HttpStatus.BAD_REQUEST);return repository.findAll(PageRequest.of(page,size,Sort.by("expenseDate").descending().and(Sort.by("id").descending())));}
 @Transactional(readOnly=true) public Map<String,BigDecimal> summary(){LocalDate today=LocalDate.now(ZoneId.of("Asia/Kolkata"));return Map.of("total",repository.total(),"monthly",repository.totalBetween(today.withDayOfMonth(1),today),"yearly",repository.totalBetween(today.withDayOfYear(1),today));}
}
