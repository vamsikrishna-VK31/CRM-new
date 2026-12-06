package com.crmnew.budgets;

import com.crmnew.expenses.Expense;
import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.persistence.EntityManager;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class Budgets {
    record Create(@NotBlank String month, @NotNull Expense.Category category,
                  @NotNull @DecimalMin("0") @Digits(integer=17,fraction=2) BigDecimal amount) {}
    record Update(@NotNull @PositiveOrZero Long version,
                  @NotNull @DecimalMin("0") @Digits(integer=17,fraction=2) BigDecimal amount) {}
    record Plan(Long id, Long version, String month, Expense.Category category, @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal amount) {}
    record Row(Long id, Long version, Expense.Category category,
               @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal amount,
               @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal actual,
               @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal remaining) {}
    record Totals(@JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal amount,
                  @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal actual,
                  @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal remaining) {}
    record Monthly(String month, List<Row> rows, Totals totals) {}

    private static final ZoneId IST=ZoneId.of("Asia/Kolkata");
    private static final BigDecimal ZERO=new BigDecimal("0.00");
    private final ExpenseBudgetRepository budgets;
    private final EntityManager db;

    Budgets(ExpenseBudgetRepository budgets, EntityManager db) {
        this.budgets=budgets; this.db=db;
    }

    @Transactional(readOnly=true)
    Monthly monthly(String rawMonth) {
        YearMonth month=rawMonth==null?YearMonth.now(IST):parseMonth(rawMonth);
        LocalDate start=month.atDay(1), end=month.plusMonths(1).atDay(1);
        var planned=new EnumMap<Expense.Category,ExpenseBudget>(Expense.Category.class);
        budgets.findByMonthStart(start).forEach(p->planned.put(p.category,p));
        var actuals=new EnumMap<Expense.Category,BigDecimal>(Expense.Category.class);
        db.createQuery("""
                select e.category,sum(e.amount) from Expense e
                where e.expenseDate>=:start and e.expenseDate<:end group by e.category
                """,Object[].class).setParameter("start",start).setParameter("end",end).getResultList()
            .forEach(r->actuals.put((Expense.Category)r[0],(BigDecimal)r[1]));
        List<Row> rows=Arrays.stream(Expense.Category.values()).map(category->{
            ExpenseBudget plan=planned.get(category);
            BigDecimal actual=actuals.getOrDefault(category,ZERO);
            if(plan==null)return new Row(null,null,category,null,actual,null);
            return new Row(plan.id,plan.version,category,plan.amount,actual,plan.amount.subtract(actual));
        }).toList();
        BigDecimal totalPlan=planned.values().stream().map(p->p.amount).reduce(ZERO,BigDecimal::add);
        BigDecimal totalActual=actuals.values().stream().reduce(ZERO,BigDecimal::add);
        return new Monthly(month.toString(),rows,new Totals(totalPlan,totalActual,totalPlan.subtract(totalActual)));
    }

    @Transactional
    Plan create(Create input) {
        LocalDate month=parseMonth(input.month()).atDay(1);
        if(budgets.existsByMonthStartAndCategory(month,input.category())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"That category already has a budget in this month");
        }
        ExpenseBudget budget=new ExpenseBudget();
        budget.monthStart=month;budget.category=input.category();budget.amount=input.amount().setScale(2);
        return view(budgets.saveAndFlush(budget));
    }

    @Transactional
    Plan update(long id,Update input) {
        ExpenseBudget budget=budgets.findById(id).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
        if(!Objects.equals(budget.version,input.version())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"The budget has changed; refresh before editing");
        }
        budget.amount=input.amount().setScale(2);
        return view(budgets.saveAndFlush(budget));
    }

    private static Plan view(ExpenseBudget budget) {
        return new Plan(budget.id,budget.version,YearMonth.from(budget.monthStart).toString(),budget.category,budget.amount);
    }

    private static YearMonth parseMonth(String month) {
        if(!month.matches("[0-9]{4}-[0-9]{2}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Month must be YYYY-MM");
        }
        try {
            YearMonth parsed=YearMonth.parse(month);
            if(parsed.getYear()<1900||parsed.getYear()>2100)throw new DateTimeException("Invalid year");
            return parsed;
        } catch(DateTimeException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Month must be between 1900-01 and 2100-12");
        }
    }
}
