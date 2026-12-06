package com.crmnew.reports;

import com.crmnew.contacts.Contact;
import com.crmnew.sales.Payment;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import java.math.BigDecimal;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ReportService {
    static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");
    static final int EXPORT_LIMIT = 2000;
    private final EntityManager db;

    public record Column(String label, String type) {}
    public record CashSummary(long receiptCount, BigDecimal cashReceived) {}
    public record Report(String name, String note, List<Column> columns, List<List<Object>> rows,
                         int page, int size, boolean hasNext, LocalDate from, LocalDate to,
                         @JsonInclude(JsonInclude.Include.NON_NULL) CashSummary cashSummary) {
        Report(String name,String note,List<Column> columns,List<List<Object>> rows,
               int page,int size,boolean hasNext,LocalDate from,LocalDate to) {
            this(name,note,columns,rows,page,size,hasNext,from,to,null);
        }
    }

    private enum Definition {
        SALES("Sales","Original posted sales. Outstanding includes tax and deducts paid receipts and posted credits.",
            "select s.reference,s.postedAt,s.customerId,s.productId,s.quantity,s.subtotal,s.tax,s.total,s.total-s.paid-s.credited,s.credited from Sale s where s.postedAt>=:start and s.postedAt<:end order by s.postedAt desc,s.id desc",
            "instant","Reference|Date:instant|Customer ID:number|Product ID:number|Quantity:number|Revenue:currency|Tax:currency|Total:currency|Outstanding:currency|Credits:currency"),
        INVENTORY("Inventory","Current stock across warehouses at current unit cost. This is not historical or FIFO valuation.",
            "select p.sku,p.name,p.category,coalesce(sum(m.quantity),0),p.unitCost,p.reorderLevel,p.active from Product p left join StockMovement m on m.productId=p.id group by p.id,p.sku,p.name,p.category,p.unitCost,p.reorderLevel,p.active order by p.name asc,p.id asc",
            "", "SKU|Product|Category|On hand:number|Unit cost:currency|Reorder at:number|Active|Stock value:currency"),
        PROFIT("Product profitability","Net of posted sales credits by event date. Gross profit excludes tax and operating expenses.",
            """
            select p.sku,p.name,sum(f.units),sum(f.revenue),sum(f.cost),sum(f.revenue-f.cost)
            from (
              select s.product_id,s.quantity as units,s.subtotal as revenue,s.unit_cost*s.quantity as cost
                from crm_sale s where s.posted_at>=:start and s.posted_at<:end
              union all
              select r.product_id,-r.quantity,-r.subtotal,-r.product_cost
                from crm_sales_return r where r.recorded_at>=:start and r.recorded_at<:end
            ) f join crm_product p on p.id=f.product_id
            group by p.id,p.sku,p.name order by sum(f.revenue-f.cost) desc,p.id asc
            """,
            "instant","SKU|Product|Net units:number|Net sales:currency|Net COGS:currency|Gross profit:currency|Gross margin:percent"),
        INVOICES("Invoice balances","Issued in the selected IST dates. Amounts and overdue flags use current linked sale balances, not balances as of the end date. Issued timestamp in exports is UTC.",
            """
            select i.number,i.issuedAt,i.dueDate,i.customerId,i.subtotal,i.tax,i.total,sum(s.credited),sum(s.paid),
                i.total-sum(s.paid)-sum(s.credited)
            from Invoice i left join InvoiceLine l on l.invoiceId=i.id join Sale s on s.id=coalesce(l.saleId,i.saleId)
            where i.issuedAt>=:start and i.issuedAt<:end and (l.saleId is not null or i.lineCount=1)
            group by i.id,i.number,i.issuedAt,i.dueDate,i.customerId,i.subtotal,i.tax,i.total
            order by i.issuedAt desc,i.id desc
            """,
            "instant","Invoice|Issued at:instant|Due date:date|Customer ID:number|Original subtotal:currency|Original tax:currency|Original total:currency|Credits:currency|Paid:currency|Outstanding:currency|Overdue"),
        CUSTOMERS("Customer directory","Current customer directory. Contact details and notes are excluded.",
            "select c.id,c.name,c.company,c.segment,c.rating from Contact c where c.kind=:contactKind order by c.name asc,c.id asc",
            "", "ID:number|Name|Company|Segment|Rating:number"),
        PAYMENTS("Payments","Recorded customer receipts. Not a bank reconciliation report.",
            "select p.reference,p.recordedAt,p.saleId,p.method,p.amount from Payment p where p.recordedAt>=:start and p.recordedAt<:end order by p.recordedAt desc,p.id desc",
            "instant","Reference|Date:instant|Sale ID:number|Method|Amount:currency"),
        CASH_RECEIPTS("Cash receipts",
            "Customer cash recorded as received. Totals cover the selected IST dates, not just this page. Excludes refunds, expenses, and opening cash.",
            """
            select p.reference,p.recordedAt,p.saleId,p.amount from Payment p
            where p.method=:cash and p.recordedAt>=:start and p.recordedAt<:end
            order by p.recordedAt desc,p.id desc
            """,
            "instant","Receipt reference|Recorded at:instant|Sale ID:number|Cash received:currency"),
        EXPENSES("Expenses","Operating expenses, grouped by their recorded expense date in the selected period.",
            "select e.reference,e.expenseDate,e.category,e.description,e.amount from Expense e where e.expenseDate>=:start and e.expenseDate<=:end order by e.expenseDate desc,e.id desc",
            "date","Reference|Expense date:date|Category|Description|Amount:currency"),
        EMPLOYEES("Employee attendance","Recorded attendance only. This report does not include pay, employee email, or performance ratings.",
            "select e.employeeCode,e.name,e.department,a.attendanceDate,a.status from Attendance a join Employee e on e.id=a.employeeId where a.attendanceDate>=:start and a.attendanceDate<=:end order by a.attendanceDate desc,a.id desc",
            "date","Code|Employee|Department|Attendance date:date|Status");

        final String label, note, hql, dateType;
        final List<Column> columns;
        Definition(String label,String note,String hql,String dateType,String spec) {
            this.label=label; this.note=note; this.hql=hql; this.dateType=dateType;
            this.columns=Arrays.stream(spec.split("\\|")).map(field->{
                String[] pair=field.split(":",2);
                return new Column(pair[0],pair.length>1?pair[1]:"text");
            }).toList();
        }
    }

    ReportService(EntityManager db) { this.db=db; }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Report page(String kind, LocalDate from, LocalDate to, int page, int size) {
        if (page<0 || page>100_000 || size<1 || size>100)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid report page");
        return query(kind,from,to,page,size,true);
    }

    @Transactional(readOnly=true)
    public Report export(String kind,LocalDate from,LocalDate to) {
        Report result=query(kind,from,to,0,EXPORT_LIMIT,false);
        if (result.hasNext()) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,
            "Export has more than 2,000 rows. Narrow the report date range or use paged access.");
        return result;
    }

    private Report query(String kind, LocalDate from, LocalDate to, int page,int size,boolean includeSummary) {
        Definition def;
        try { def=Definition.valueOf(kind.toUpperCase(Locale.ROOT).replace('-','_')); }
        catch (IllegalArgumentException e) { throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Unknown report"); }
        Query q=def==Definition.PROFIT?db.createNativeQuery(def.hql):db.createQuery(def.hql);
        if(def==Definition.CUSTOMERS) q.setParameter("contactKind",Contact.Kind.CUSTOMER);
        CashSummary cashSummary=null;
        if (!def.dateType.isEmpty()) {
            LocalDate today=LocalDate.now(BUSINESS_ZONE);
            if(to==null) to=today;
            if(to.getYear()<1900 || to.getYear()>2100)
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose an end date between 1900 and 2100");
            if(from==null) from=def==Definition.CASH_RECEIPTS?to:to.minusDays(29);
            if(from.getYear()<1900 || from.isAfter(to) || ChronoUnit.DAYS.between(from,to)>365)
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose a date range of at most 366 days");
            if("instant".equals(def.dateType)) {
                Instant start=from.atStartOfDay(BUSINESS_ZONE).toInstant();
                Instant end=to.plusDays(1).atStartOfDay(BUSINESS_ZONE).toInstant();
                q.setParameter("start",start);
                q.setParameter("end",end);
                if(def==Definition.CASH_RECEIPTS) {
                    q.setParameter("cash",Payment.Method.CASH);
                    if(includeSummary) {
                        var totals=db.createQuery("""
                            select count(p),sum(p.amount) from Payment p
                            where p.method=:cash and p.recordedAt>=:start and p.recordedAt<:end
                            """,Object[].class)
                            .setParameter("cash",Payment.Method.CASH)
                            .setParameter("start",start).setParameter("end",end).getSingleResult();
                        cashSummary=new CashSummary((Long)totals[0],
                            totals[1]==null?new BigDecimal("0.00"):(BigDecimal)totals[1]);
                    }
                }
            } else {
                q.setParameter("start",from);q.setParameter("end",to);
            }
        } else { from=null;to=null; }
        @SuppressWarnings("unchecked")
        List<Object[]> data=q.setFirstResult(Math.multiplyExact(page,size)).setMaxResults(size+1).getResultList();
        List<List<Object>> rows=data.stream().limit(size).map(record->row(def,record)).toList();
        return new Report(def.label,def.note,def.columns,rows,page,size,data.size()>size,from,to,cashSummary);
    }

    private List<Object> row(Definition def,Object[] arr) {
        List<Object> row=new ArrayList<>(Arrays.asList(arr));
        for(int i=0;i<row.size();i++) if(row.get(i) instanceof Enum<?> c) row.set(i,c.name());
        if(def==Definition.INVENTORY) row.add(((BigDecimal)arr[4]).multiply(BigDecimal.valueOf(((Number)arr[3]).longValue())));
        if(def==Definition.INVOICES) {
            BigDecimal credits=(BigDecimal)arr[7],paid=(BigDecimal)arr[8],remaining=(BigDecimal)arr[9];
            if(remaining.signum()<0 || credits.signum()<0 || paid.signum()<0)
                throw new ResponseStatusException(HttpStatus.CONFLICT,"The linked sale ledger does not match its invoice");
            row.add(remaining.signum()>0&&((LocalDate)arr[2]).isBefore(LocalDate.now(BUSINESS_ZONE)));
        }
        if(def==Definition.PROFIT) {
            BigDecimal revenue=(BigDecimal)arr[3],profit=(BigDecimal)arr[5];
            row.add(revenue.signum()<=0?null:profit.multiply(BigDecimal.valueOf(100)).divide(revenue,2,java.math.RoundingMode.HALF_UP));
        }
        return Collections.unmodifiableList(row);
    }
}
