package com.crmnew.staff;

import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.JpaRepository;

interface EmployeeRepository extends JpaRepository<Employee,Long> {
    Slice<Employee> findAllBy(Pageable p);
    Slice<Employee> findByActiveTrue(Pageable p);
    boolean existsByEmployeeCodeIgnoreCase(String code);
    boolean existsByEmployeeCodeIgnoreCaseAndIdNot(String code,long id);
}
