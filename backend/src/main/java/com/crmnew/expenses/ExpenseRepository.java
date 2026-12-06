package com.crmnew.expenses;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
public interface ExpenseRepository extends JpaRepository<Expense,Long>{
 @Query("select coalesce(sum(e.amount),0) from Expense e") BigDecimal total();
 @Query("select coalesce(sum(e.amount),0) from Expense e where e.expenseDate>=:start and e.expenseDate<=:end") BigDecimal totalBetween(@Param("start") LocalDate start,@Param("end") LocalDate end);
}
