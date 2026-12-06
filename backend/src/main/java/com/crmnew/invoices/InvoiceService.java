package com.crmnew.invoices;

import com.crmnew.sales.Sale;
import com.crmnew.sales.SaleRepository;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.*;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class InvoiceService {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");
    private final InvoiceRepository invoices;
    private final SaleRepository sales;

    public record IssueRequest(@NotNull @Positive Long saleId, LocalDate dueDate) {}
    public enum Status { OPEN, PART_PAID, PAID, CREDITED }
    public record InvoiceView(long id, String number, long saleId, String saleReference, long customerId,
                              LocalDate issuedDate, LocalDate dueDate, BigDecimal subtotal, BigDecimal tax,
                              BigDecimal total, BigDecimal paid, BigDecimal credited, BigDecimal outstanding, Status status, boolean overdue) {}
    public record InvoicePage(java.util.List<InvoiceView> content, int number, int size, long totalElements, int totalPages) {}

    public InvoiceService(InvoiceRepository invoices, SaleRepository sales) {
        this.invoices = invoices;
        this.sales = sales;
    }

    @Transactional
    public InvoiceView issue(IssueRequest request, String actor) {
        if (request.saleId() == null || request.saleId() < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A valid posted sale ID is required.");
        }
        // Reuse the sale row lock used by payment recording. Concurrent issuance and payment serialize.
        var sale = sales.lockById(request.saleId()).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Posted sale not found."));
        if (invoices.existsBySaleId(sale.id)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An invoice already exists for this sale.");
        }
        Instant now = Instant.now();
        LocalDate today = now.atZone(BUSINESS_ZONE).toLocalDate();
        LocalDate due = request.dueDate() == null ? today.plusDays(30) : request.dueDate();
        if (due.isBefore(today) || due.isAfter(today.plusYears(10))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Due date must be within 10 years of the issue date and not earlier than it.");
        }
        return view(invoices.saveAndFlush(new Invoice(sale, today, due, now, actor)), sale, today);
    }

    @Transactional(readOnly = true)
    public InvoiceView get(long id) {
        var invoice = invoices.findById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Invoice not found."));
        return view(invoice, sales.findById(invoice.saleId).orElse(null), LocalDate.now(BUSINESS_ZONE));
    }

    @Transactional(readOnly = true)
    public InvoicePage list(int page, int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a non-negative page and a page size from 1 to 100.");
        }
        var records = invoices.findAll(PageRequest.of(page, size, Sort.by("id").descending()));
        Map<Long, Sale> related = sales.findAllById(records.stream().map(i -> i.saleId).toList()).stream()
                .collect(Collectors.toMap(s -> s.id, Function.identity()));
        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        var views = records.stream().map(i -> view(i, related.get(i.saleId), today)).toList();
        return new InvoicePage(views, records.getNumber(), records.getSize(), records.getTotalElements(), records.getTotalPages());
    }

    private static InvoiceView view(Invoice invoice, Sale sale, LocalDate today) {
        if (sale == null || sale.paid == null || sale.credited == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The linked sale payment ledger is unavailable.");
        }
        BigDecimal paid = sale.paid;
        BigDecimal credited = sale.credited;
        BigDecimal remaining = invoice.total.subtract(paid).subtract(credited);
        if (remaining.signum() < 0 || paid.signum() < 0 || credited.signum() < 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The linked sale payment ledger does not match the invoice total.");
        }
        Status status = remaining.signum() == 0 ? (credited.signum() > 0 ? Status.CREDITED : Status.PAID)
                : paid.signum() > 0 ? Status.PART_PAID : Status.OPEN;
        return new InvoiceView(invoice.id, invoice.number, invoice.saleId, invoice.saleReference, invoice.customerId,
                invoice.issuedDate, invoice.dueDate, invoice.subtotal, invoice.tax, invoice.total, paid, credited, remaining, status,
                remaining.signum() > 0 && invoice.dueDate.isBefore(today));
    }
}
