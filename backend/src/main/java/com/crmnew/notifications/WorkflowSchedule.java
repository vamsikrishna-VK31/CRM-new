package com.crmnew.notifications;

import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name="crm.workflow.enabled",havingValue="true",matchIfMissing=true)
class WorkflowSchedule {
    private static final Logger LOG=LoggerFactory.getLogger(WorkflowSchedule.class);
    private final WorkflowReminders reminders;

    WorkflowSchedule(WorkflowReminders reminders){this.reminders=reminders;}

    @Scheduled(initialDelayString="${crm.workflow.initial-delay-ms:60000}",fixedDelayString="${crm.workflow.delay-ms:300000}")
    void process(){
        int count=reminders.scan(Instant.now());
        if(count>0)LOG.info("Recorded {} in-app workflow occurrences",count);
    }
}
