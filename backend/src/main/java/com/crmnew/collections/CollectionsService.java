package com.crmnew.collections;

import com.crmnew.invoices.InvoiceService;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class CollectionsService {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");
    // Use the original invoice snapshot and the sale payment ledger. Follow-up data cannot change money.
    private static final String SELECT = """
        select i.id, i.invoice_number, i.customer_id, c.name as customer_name, i.due_date,
               i.total, sum(s.paid) as paid, sum(s.credited) as credited,
               i.total - sum(s.paid) - sum(s.credited) as outstanding
          from crm_invoice i
          left join crm_invoice_line l on l.invoice_id=i.id
          join crm_sale s on coalesce(l.sale_id,i.sale_id)=s.id
          join crm_contact c on i.customer_id = c.id
         where l.sale_id is not null or i.line_count=1
         group by i.id,i.invoice_number,i.customer_id,c.name,i.due_date,i.total
        """;

    enum Filter { ALL, OVERDUE, ACTION_DUE }
    enum AgeBucket { NOT_DUE, DUE_TODAY, DAYS_1_30, DAYS_31_60, DAYS_61_90, OVER_90 }
    record Update(@PositiveOrZero Long version,
                  @Pattern(regexp = "[A-Za-z0-9_.@-]{3,80}") String assignee,
                  LocalDate nextActionDate, @NotNull CollectionFollowUp.Status status,
                  @Size(max = 2000) String note) {}
    record FollowUp(long version, String assignee, LocalDate nextActionDate, CollectionFollowUp.Status status,
                    String note, Instant updatedAt, String updatedBy) {}
    record Row(long invoiceId, String invoiceNumber, long customerId, String customerName, LocalDate dueDate,
               BigDecimal total, BigDecimal paid, BigDecimal credited, BigDecimal outstanding, long daysOverdue, AgeBucket ageBucket,
               FollowUp followUp) {}
    record Page(List<Row> rows, int page, int size, boolean hasNext) {}

    private final JdbcTemplate jdbc;
    private final InvoiceService invoices;
    private final CollectionFollowUpRepository followUps;

    CollectionsService(JdbcTemplate jdbc, InvoiceService invoices, CollectionFollowUpRepository followUps) {
        this.jdbc = jdbc;
        this.invoices = invoices;
        this.followUps = followUps;
    }

    @Transactional(readOnly = true)
    public Page list(int page, int size, Filter filter) {
        if (page < 0 || page > 10_000 || size < 1 || size > 100) throw problem(HttpStatus.BAD_REQUEST, "Invalid collections page");
        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        String suffix = switch (filter) {
            case ALL -> "";
            case OVERDUE -> " and due_date < ?";
            case ACTION_DUE -> " and f.next_action_date <= ?";
        };
        String sql = """
            select b.*, f.version, f.assignee, f.next_action_date, f.status, f.note, f.updated_at, f.updated_by
              from ( %s ) b
              left join crm_collection_followup f on b.id = f.invoice_id
             where outstanding > 0 %s
             order by due_date asc, b.id asc limit ? offset ?
            """.formatted(SELECT, suffix);
        Object[] args = filter == Filter.ALL ? new Object[]{size + 1, (long)page * size}
                : new Object[]{today, size + 1, (long)page * size};
        var rows = jdbc.query(sql, (rs, n) -> row(rs, today), args);
        return new Page(List.copyOf(rows.subList(0, Math.min(size, rows.size()))), page, size,
                page < 10_000 && rows.size() > size);
    }

    @Transactional
    public FollowUp save(long id, Update input, String actor) {
        if (input.nextActionDate != null && (input.nextActionDate.getYear() < 1900 || input.nextActionDate.getYear() > 2100))
            throw problem(HttpStatus.BAD_REQUEST, "Invalid next-action date");
        InvoiceService.InvoiceView invoice = invoices.get(id);
        if (invoice.outstanding().signum() <= 0) throw problem(HttpStatus.CONFLICT, "Invoice is no longer outstanding");
        String assignee = input.assignee == null ? null : input.assignee.toLowerCase(Locale.ROOT);
        if (assignee != null && !"admin".equals(assignee)) {
            Integer matches = jdbc.queryForObject("""
                select count(*) from crm_account where username = ? and enabled = true
                  and role in ('SUPER_ADMIN', 'BUSINESS_OWNER', 'MANAGER', 'ACCOUNTANT')
                """, Integer.class, assignee);
            if (matches == null || matches == 0) throw problem(HttpStatus.BAD_REQUEST, "Enter an active finance account username");
        }
        var followUp = followUps.findById(id).orElseGet(CollectionFollowUp::new);
        if (!Objects.equals(followUp.version, input.version))
            throw problem(HttpStatus.CONFLICT, "Follow-up has changed; refresh before retrying");
        followUp.invoiceId = id;
        followUp.assignee = assignee;
        followUp.status = input.status;
        followUp.nextActionDate = input.nextActionDate;
        followUp.note = input.note == null || input.note.isBlank() ? null : input.note.strip();
        followUp.updatedAt = Instant.now();
        followUp.updatedBy = actor;
        return view(followUps.saveAndFlush(followUp));
    }

    private static FollowUp view(CollectionFollowUp f) {
        return new FollowUp(f.version, f.assignee, f.nextActionDate, f.status, f.note, f.updatedAt, f.updatedBy);
    }

    private static Row row(ResultSet rs, LocalDate today) throws SQLException {
        LocalDate due = rs.getObject("due_date", LocalDate.class);
        long age = ChronoUnit.DAYS.between(due, today);
        Long version = rs.getObject("version", Long.class);
        FollowUp followUp = version == null ? null : new FollowUp(version, rs.getString("assignee"),
                rs.getObject("next_action_date", LocalDate.class), CollectionFollowUp.Status.valueOf(rs.getString("status")),
                rs.getString("note"), rs.getObject("updated_at", OffsetDateTime.class).toInstant(), rs.getString("updated_by"));
        return new Row(rs.getLong("id"), rs.getString("invoice_number"), rs.getLong("customer_id"),
                rs.getString("customer_name"), due, rs.getBigDecimal("total"), rs.getBigDecimal("paid"),
                rs.getBigDecimal("credited"), rs.getBigDecimal("outstanding"), Math.max(0, age), bucket(age), followUp);
    }

    private static AgeBucket bucket(long days) {
        if (days < 0) return AgeBucket.NOT_DUE;
        if (days == 0) return AgeBucket.DUE_TODAY;
        if (days <= 30) return AgeBucket.DAYS_1_30;
        if (days <= 60) return AgeBucket.DAYS_31_60;
        if (days <= 90) return AgeBucket.DAYS_61_90;
        return AgeBucket.OVER_90;
    }

    private static ResponseStatusException problem(HttpStatus status, String detail) {
        return new ResponseStatusException(status, detail);
    }
}
