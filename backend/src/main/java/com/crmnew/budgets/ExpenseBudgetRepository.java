package com.crmnew.budgets;

import com.crmnew.expenses.Expense;
import java.time.LocalDate;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

interface ExpenseBudgetRepository extends JpaRepository<ExpenseBudget,Long> {
    List<ExpenseBudget> findByMonthStart(LocalDate monthStart);
    boolean existsByMonthStartAndCategory(LocalDate monthStart, Expense.Category category);
}
