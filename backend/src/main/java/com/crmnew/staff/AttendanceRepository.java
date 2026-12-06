package com.crmnew.staff;

import java.time.LocalDate;
import java.util.Optional;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.JpaRepository;

interface AttendanceRepository extends JpaRepository<Attendance,Long> {
    Optional<Attendance> findByEmployeeIdAndAttendanceDate(long employeeId,LocalDate date);
    Slice<Attendance> findByEmployeeId(long employeeId,Pageable p);
    Slice<Attendance> findAllBy(Pageable p);
}
