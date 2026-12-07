package com.crmnew.migration;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CI supplies an empty PostgreSQL database, so Flyway migration and Hibernate validate run together. */
@EnabledIfEnvironmentVariable(named = "CRM_DB_URL", matches = "^jdbc:postgresql:.*")
@ActiveProfiles("postgres")
@SpringBootTest
class PostgresSchemaIntegrationTest {
    @Autowired Flyway flyway;
    @Autowired JdbcTemplate jdbc;

    @Test void matchesVersionedSchemaAndEnforcesReferences() {
        assertEquals(0, flyway.info().pending().length);
        assertTrue(flyway.info().applied().length >= 4);
        assertEquals(1, jdbc.queryForObject("""
            SELECT count(*) FROM information_schema.table_constraints
            WHERE table_name='crm_invoice' AND constraint_type='FOREIGN KEY'
            AND constraint_name IN (
                SELECT constraint_name FROM information_schema.key_column_usage
                WHERE table_name='crm_invoice' AND column_name='sale_id'
            )
            """, Integer.class));
        assertEquals(2, jdbc.queryForObject("""
            SELECT count(*) FROM information_schema.key_column_usage
            WHERE table_schema=current_schema() AND table_name='crm_account'
              AND constraint_name='fk_account_custom_role'
              AND column_name IN ('custom_role_id','role')
            """, Integer.class));
        assertEquals(2, jdbc.queryForObject("""
            SELECT count(*) FROM information_schema.table_constraints
            WHERE table_schema=current_schema() AND table_name='crm_custom_workflow_run'
              AND ((constraint_name='uq_custom_workflow_run' AND constraint_type='UNIQUE')
                OR (constraint_name='fk_custom_workflow_run_revision' AND constraint_type='FOREIGN KEY'))
            """, Integer.class));
    }
}
