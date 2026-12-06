package com.crmnew.expenses;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Instant;
@Entity @Table(name="crm_expense")
public class Expense {
 @Id @GeneratedValue(strategy=GenerationType.IDENTITY) public Long id;
 @Column(nullable=false,unique=true,length=80) public String reference;
 @Enumerated(EnumType.STRING) @Column(nullable=false) public Category category;
 @Column(nullable=false,precision=19,scale=2) public BigDecimal amount;
 @Column(nullable=false) public LocalDate expenseDate;
 @Column(nullable=false,length=500) public String description;
 @Column(nullable=false) public Instant recordedAt;
 @Column(nullable=false) public String recordedBy;
 public enum Category {OFFICE,EMPLOYEE,UTILITY,RENT,TRAVEL,OTHER}
}
