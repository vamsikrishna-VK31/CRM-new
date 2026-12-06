package com.crmnew.budgets;

import com.crmnew.expenses.Expense;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "crm_expense_budget", uniqueConstraints = @UniqueConstraint(
        name = "uq_expense_budget_month_category", columnNames = {"month_start","category"}))
class ExpenseBudget {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long id;
    @Version Long version;
    @Column(name="month_start", nullable=false, updatable=false) LocalDate monthStart;
    @Enumerated(EnumType.STRING) @Column(nullable=false,updatable=false,length=24) Expense.Category category;
    @Column(nullable=false,precision=19,scale=2) BigDecimal amount;
}
