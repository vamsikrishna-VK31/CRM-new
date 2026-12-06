package com.crmnew.relationships;

import com.crmnew.contacts.Contact;
import com.crmnew.contacts.ContactRepository;
import com.crmnew.contacts.ContactService;
import com.crmnew.staff.StaffOutcomeLedger;
import org.springframework.beans.factory.annotation.Autowired;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class Relationships {
    record Conversion(Long leadId, Long customerId, Instant convertedAt, boolean created) {}
    record TimelineEntry(Long id, String type, String reference, Long saleId, Instant at, BigDecimal amount) {}
    record Timeline(List<TimelineEntry> entries, int page, int size, boolean hasNext) {}
    private static final String TIMELINE = """
            select activity_id, activity_type, reference, sale_id, occurred_at, amount from (
                select s.id as activity_id, 'PURCHASE' as activity_type, s.reference,
                       s.id as sale_id, s.posted_at as occurred_at, s.total as amount
                from crm_sale s where s.customer_id=?
                union all
                select p.id as activity_id, 'PAYMENT' as activity_type, p.reference,
                       p.sale_id, p.recorded_at as occurred_at, p.amount
                from crm_sale_payment p join crm_sale s on p.sale_id=s.id where s.customer_id=?
                union all
                select r.id as activity_id, 'CREDIT' as activity_type, r.reference,
                       r.sale_id, r.recorded_at as occurred_at, -r.total as amount
                from crm_sales_return r join crm_sale s on r.sale_id=s.id where s.customer_id=?
            ) timeline
            order by occurred_at desc, activity_type asc, activity_id desc
            limit ? offset ?
            """;
    private final LeadConversionRepository conversions;
    private final ContactRepository contacts;
    private final ContactService contactService;
    private final JdbcTemplate jdbc;
    @Autowired(required=false) private StaffOutcomeLedger outcomeLedger;

    Relationships(LeadConversionRepository conversions, ContactRepository contacts, ContactService contactService,
                  JdbcTemplate jdbc) {
        this.conversions = conversions;
        this.contacts = contacts;
        this.contactService = contactService;
        this.jdbc = jdbc;
    }

    @Transactional
    Conversion convert(long id, long version, String actor) {
        Contact lead = contacts.lockByIdAndKind(id, Contact.Kind.LEAD)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        var existing = conversions.findByLeadId(id);
        if (existing.isPresent()) return result(existing.orElseThrow(), false);
        if (!Objects.equals(lead.version, version)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Lead has changed; refresh before converting");
        }
        Contact customer = contactService.create(Contact.Kind.CUSTOMER, new ContactService.Input(
                lead.name, lead.company, lead.email, lead.phone, null, null, null, lead.gstNumber,
                lead.address, lead.segment, lead.rating, null, null, null, null));
        Contact.Stage before=lead.stage;
        lead.stage = Contact.Stage.WON;
        var conversion = conversions.saveAndFlush(new LeadConversion(lead, customer, Instant.now(), actor));
        if(outcomeLedger!=null) outcomeLedger.recordLead(id,before,lead.stage);
        return result(conversion, true);
    }

    @Transactional(readOnly = true)
    Timeline timeline(long id, int page, int size) {
        if (page < 0 || page > 10000 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid timeline page");
        }
        contacts.findByIdAndKind(id, Contact.Kind.CUSTOMER)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        List<TimelineEntry> rows = jdbc.query(TIMELINE, (rs, row) -> new TimelineEntry(
                rs.getLong("activity_id"), rs.getString("activity_type"), rs.getString("reference"),
                rs.getLong("sale_id"), rs.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                rs.getBigDecimal("amount")), id, id, id, size + 1, (long) page * size);
        return new Timeline(List.copyOf(rows.subList(0, Math.min(size, rows.size()))), page, size,
                page < 10000 && rows.size() > size);
    }

    private static Conversion result(LeadConversion c, boolean created) {
        return new Conversion(c.leadId, c.customerId, c.convertedAt, created);
    }
}
