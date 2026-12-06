package com.crmnew.purchasing;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

@Repository
class SupplierCashLedger {
    private final JdbcTemplate jdbc;

    SupplierCashLedger(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    void reserve(String reference,SupplierCashEvent.Kind kind,BigDecimal amount,Instant at,String actor) {
        // A plain INSERT, not a JPA merge: concurrent transactions cannot claim the same
        // reference as different settlement types, even when they write disjoint orders.
        try {
            jdbc.update("""
                INSERT INTO crm_supplier_cash_event(reference,kind,amount,recorded_at,actor)
                VALUES (?,?,?,?,?)
                """, reference,kind.name(),amount,OffsetDateTime.ofInstant(at,ZoneOffset.UTC),actor);
        } catch (DataIntegrityViolationException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"This settlement reference already belongs to another request");
        }
    }

    void insertMatch(String settlement,String alias,String bank,LocalDate date,BigDecimal amount,Instant at,String actor) {
        try {
            jdbc.update("""
                INSERT INTO crm_supplier_debit_match(settlement_reference,account_alias,bank_reference,debit_date,
                    amount,recorded_at,actor)
                VALUES (?,?,?,?,?,?,?)
                """, settlement,alias,bank,date,amount,OffsetDateTime.ofInstant(at,ZoneOffset.UTC),actor);
        } catch (DataIntegrityViolationException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"The debit or settlement is already matched");
        }
    }
}
