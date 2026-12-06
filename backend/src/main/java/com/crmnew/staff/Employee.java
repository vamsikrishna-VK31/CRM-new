package com.crmnew.staff;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name="crm_employee")
class Employee {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Version Long version;
    @Column(name="employee_code",nullable=false,unique=true,length=32) String employeeCode;
    @Column(nullable=false,length=180) String name;
    @Column(nullable=false,length=120) String department;
    @Column(length=254) String email;
    @Column(nullable=false) boolean active;
    @Column(nullable=false) Instant createdAt;
}
