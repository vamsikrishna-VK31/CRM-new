package com.crmnew.tasks;

import java.time.LocalDate;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.JpaRepository;

interface TaskRepository extends JpaRepository<CrmTask,Long> {
    Slice<CrmTask> findAllBy(Pageable page);
    Slice<CrmTask> findByState(CrmTask.State state,Pageable page);
    Slice<CrmTask> findByStateAndDueDateBefore(CrmTask.State state,LocalDate today,Pageable page);
}
