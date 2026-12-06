package com.crmnew.notifications;

import java.time.LocalDate;
import org.springframework.data.jpa.repository.JpaRepository;

interface WorkflowAlertRepository extends JpaRepository<WorkflowAlert,Long> {
    boolean existsByWorkspaceKeyAndTypeAndSubjectIdAndOccurrenceDate(
            String workspaceKey,WorkflowAlert.Type type,Long subjectId,LocalDate occurrenceDate);
}
