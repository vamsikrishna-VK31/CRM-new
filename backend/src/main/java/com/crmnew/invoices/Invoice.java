package com.crmnew.invoices;

import com.crmnew.sales.Sale;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Locale;

/** Immutable header and total snapshot; primary sale ID preserves legacy invoice identity. */
@Entity
@Table(name = "crm_invoice", uniqueConstraints = {
        @UniqueConstraint(name = "uq_crm_invoice_sale", columnNames = "sale_id"),
        @UniqueConstraint(name = "uq_crm_invoice_number", columnNames = "invoice_number")
})
public class Invoice {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
    @Column(name = "sale_id", nullable = false, updatable = false)
    Long saleId;
    @Column(name = "invoice_number", nullable = false, length = 40, updatable = false)
    String number;
    @Column(name = "sale_reference", nullable = false, length = 80, updatable = false)
    String saleReference;
    @Column(name = "customer_id", nullable = false, updatable = false)
    Long customerId;
    @Column(name = "issued_date", nullable = false, updatable = false)
    LocalDate issuedDate;
    @Column(name = "due_date", nullable = false, updatable = false)
    LocalDate dueDate;
    @Column(name = "issued_at", nullable = false, updatable = false)
    Instant issuedAt;
    @Column(name = "issued_by", nullable = false, length = 120, updatable = false)
    String issuedBy;
    @org.hibernate.annotations.ColumnDefault("1")
    @Column(nullable=false,updatable=false) int lineCount=1;
    @Column(nullable = false, precision = 19, scale = 2, updatable = false)
    BigDecimal subtotal;
    @Column(nullable = false, precision = 19, scale = 2, updatable = false)
    BigDecimal tax;
    @Column(nullable = false, precision = 19, scale = 2, updatable = false)
    BigDecimal total;

    @Column(length=180, updatable=false) String sellerName;
    @Column(length=255, updatable=false) String sellerAddress;
    @Column(length=180, updatable=false) String buyerName;
    @Column(length=255, updatable=false) String buyerAddress;
    @org.hibernate.annotations.ColumnDefault("false")
    @Column(nullable=false, updatable=false) boolean documentDetailsCaptured;

    protected Invoice() {}

    Invoice(Sale sale, LocalDate issuedDate, LocalDate dueDate, Instant issuedAt, String actor) {
        this.saleId = sale.id;
        this.number = String.format(Locale.ROOT, "INV-%08d", sale.id);
        this.saleReference = sale.reference;
        this.customerId = sale.customerId;
        this.issuedDate = issuedDate;
        this.dueDate = dueDate;
        this.issuedAt = issuedAt;
        this.issuedBy = actor;
        this.subtotal = sale.subtotal;
        this.tax = sale.tax;
        this.total = sale.total;
    }
}
