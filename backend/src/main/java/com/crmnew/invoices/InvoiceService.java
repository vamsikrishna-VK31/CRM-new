package com.crmnew.invoices;

import com.crmnew.catalog.Product;
import com.crmnew.catalog.ProductRepository;
import com.crmnew.contacts.Contact;
import com.crmnew.contacts.ContactRepository;
import org.springframework.beans.factory.annotation.Value;
import com.crmnew.sales.Sale;
import com.crmnew.sales.SaleRepository;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class InvoiceService {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");
    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private final InvoiceRepository invoices;
    private final SaleRepository sales;
    private final InvoiceLineRepository lines;
    private final ProductRepository products;
    private final ContactRepository contacts;
    private final String sellerName;
    private final String sellerAddress;


    public record IssueRequest(@NotNull @Positive Long saleId, LocalDate dueDate) {}
    public record ConsolidatedRequest(@NotNull @Size(min=2,max=30) List<@NotNull @Positive Long> saleIds, LocalDate dueDate) {}
    public enum Status { OPEN, PART_PAID, PAID, CREDITED }
    public enum BalanceFilter { ALL, OUTSTANDING, OVERDUE }
    public record InvoiceItem(long saleId,String saleReference,long productId,long quantity,
                              BigDecimal subtotal,BigDecimal tax,BigDecimal total,BigDecimal outstanding,
                              String itemName,String itemSku,BigDecimal unitPrice,BigDecimal lineDiscount) {}
    public record InvoiceView(long id, String number, long saleId, String saleReference, long customerId,
                              LocalDate issuedDate, LocalDate dueDate, BigDecimal subtotal, BigDecimal tax,
                              BigDecimal total, BigDecimal paid, BigDecimal credited, BigDecimal outstanding, Status status,
                              boolean overdue,List<InvoiceItem> lines,String buyerName) {}
    public record InvoiceDocument(InvoiceView invoice,String sellerName,String sellerAddress,
                                  String buyerAddress,boolean detailsCaptured) {}
    public record InvoicePage(List<InvoiceView> content, int number, int size, long totalElements, int totalPages) {}

    public InvoiceService(InvoiceRepository invoices, SaleRepository sales, InvoiceLineRepository lines,
                          ProductRepository products,ContactRepository contacts,
                          @Value("${crm.billing.seller-name:${CRM_BILLING_SELLER_NAME:}}") String name,
                          @Value("${crm.billing.seller-address:${CRM_BILLING_SELLER_ADDRESS:}}") String address) {
        this.invoices = invoices;
        this.sales = sales;
        this.lines = lines;
        this.products = products;
        this.contacts = contacts;
        this.sellerName = normalized(name,180);
        this.sellerAddress = sellerName==null?null:normalized(address,255);
    }


    @Transactional
    public InvoiceView issue(IssueRequest request, String actor) {
        if (request.saleId()==null || request.saleId()<1) {
            throw failure(HttpStatus.BAD_REQUEST,"A valid posted sale ID is required.");
        }
        return issue(List.of(request.saleId()),request.dueDate(),actor);
    }

    @Transactional
    public InvoiceView consolidate(ConsolidatedRequest request,String actor){
        if(request.saleIds()==null||request.saleIds().size()<2||request.saleIds().size()>30)
            throw failure(HttpStatus.BAD_REQUEST,"Choose between two and 30 distinct posted sale IDs.");
        return issue(request.saleIds(),request.dueDate(),actor);
    }

    private InvoiceView issue(List<Long> selected, LocalDate dueDate,String actor){
        if(selected.stream().anyMatch(id->id==null||id<1)||new HashSet<>(selected).size()!=selected.size())
            throw failure(HttpStatus.BAD_REQUEST,"Choose distinct valid posted sale IDs.");
        Instant now=Instant.now();
        LocalDate today=now.atZone(BUSINESS_ZONE).toLocalDate();
        LocalDate due=dueDate==null?today.plusDays(30):dueDate;
        if(due.isBefore(today)||due.isAfter(today.plusYears(10)))
            throw failure(HttpStatus.BAD_REQUEST,"Due date must be within 10 years of the issue date and not earlier than it.");
        // Global ascending order avoids deadlocks when invoices share any candidate line.
        List<Sale> ordered=selected.stream().sorted().map(id->sales.lockById(id).orElseThrow(()->
            failure(HttpStatus.NOT_FOUND,"Posted sale "+id+" not found."))).toList();
        Sale first=ordered.getFirst();
        if(ordered.stream().anyMatch(sale->!Objects.equals(sale.customerId,first.customerId)))
            throw failure(HttpStatus.CONFLICT,"All posted sales must belong to the same customer.");
        if(lines.existsBySaleIdIn(selected)||invoices.existsBySaleIdIn(selected))
            throw failure(HttpStatus.CONFLICT,"An invoice already exists for at least one selected sale.");
        Invoice invoice=new Invoice(first,today,due,now,actor);
        invoice.lineCount=ordered.size();
        invoice.subtotal=sumMoney(ordered.stream().map(s->s.subtotal).toList());
        invoice.tax=sumMoney(ordered.stream().map(s->s.tax).toList());
        invoice.total=sumMoney(ordered.stream().map(s->s.total).toList());
        invoice.documentDetailsCaptured=true;
        invoice.sellerName=sellerName;
        invoice.sellerAddress=sellerAddress;
        contacts.findByIdAndKind(first.customerId,Contact.Kind.CUSTOMER).ifPresent(contact->{
            invoice.buyerName=normalized(contact.company,180);
            if(invoice.buyerName==null)invoice.buyerName=normalized(contact.name,180);
            invoice.buyerAddress=normalized(contact.address,255);
        });
        var byProduct=products.findAllById(ordered.stream().map(sale->sale.productId).distinct().toList())
            .stream().collect(Collectors.toMap(p->p.id,Function.identity()));
        invoices.saveAndFlush(invoice);
        var items=lines.saveAllAndFlush(ordered.stream().map(sale->{
            var line=new InvoiceLine(invoice.id,sale);
            Product product=byProduct.get(sale.productId);
            if(product!=null){
                line.itemName=normalized(product.name,180);
                line.itemSku=normalized(product.sku,80);
            }
            line.billedUnitPrice=sale.unitPrice;
            line.billedDiscount=sale.discount;
            return line;
        }).toList());
        return view(invoice,items,ordered.stream().collect(Collectors.toMap(s->s.id,Function.identity())),today);
    }

    private static String normalized(String value,int limit) {
        if(value==null)return null;
        String clean=value.replaceAll("[\\p{Cntrl}\\p{Z}]+"," ").strip();
        if(clean.isEmpty())return null;
        if(clean.length()<=limit)return clean;
        int end=limit;
        if(Character.isHighSurrogate(clean.charAt(end-1)))end--;
        return clean.substring(0,end);
    }

    private static BigDecimal sumMoney(List<BigDecimal> amounts){
        BigDecimal result=amounts.stream().reduce(ZERO,BigDecimal::add);
        if(result.precision()>19)
            throw failure(HttpStatus.BAD_REQUEST,"The combined amount exceeds the invoice limit.");
        return result;
    }

    @Transactional(readOnly = true,isolation=Isolation.REPEATABLE_READ)
    public InvoiceView get(long id) {
        var invoice=invoices.findById(id).orElseThrow(()->failure(HttpStatus.NOT_FOUND,"Invoice not found."));
        return views(List.of(invoice)).getFirst();
    }

    @Transactional(readOnly = true,isolation=Isolation.REPEATABLE_READ)
    public InvoiceDocument document(long id) {
        var invoice=invoices.findById(id).orElseThrow(()->failure(HttpStatus.NOT_FOUND,"Invoice not found."));
        return new InvoiceDocument(views(List.of(invoice)).getFirst(),invoice.sellerName,invoice.sellerAddress,
            invoice.buyerAddress,invoice.documentDetailsCaptured);
    }

    @Transactional(readOnly = true,isolation=Isolation.REPEATABLE_READ)
    public InvoicePage list(int page, int size, String query, BalanceFilter balance) {
        if (page<0 || page>100_000 || size<1 || size>100 || query.length()>80)
            throw failure(HttpStatus.BAD_REQUEST,"Use a search of at most 80 characters and a page size from 1 to 100.");
        var pageable=PageRequest.of(page,size,Sort.by("id").descending());
        String phrase=query.strip().toLowerCase(Locale.ROOT);
        String pattern=phrase.isEmpty()?"":"%"+phrase.replace("!","!!").replace("%","!%").replace("_","!_")+"%";
        var records=phrase.isEmpty()&&balance==BalanceFilter.ALL ? invoices.findAll(pageable)
                : invoices.filter(pattern,balance!=BalanceFilter.ALL,balance==BalanceFilter.OVERDUE,
                        LocalDate.now(BUSINESS_ZONE),pageable);
        return new InvoicePage(views(records.getContent()),records.getNumber(),records.getSize(),records.getTotalElements(),records.getTotalPages());
    }

    private List<InvoiceView> views(List<Invoice> records){
        if(records.isEmpty())return List.of();
        var items=lines.findByInvoiceIdInOrderBySaleIdAsc(records.stream().map(i->i.id).toList());
        var itemsByInvoice=items.stream().collect(Collectors.groupingBy(i->i.invoiceId));
        var saleIds=new HashSet<>(items.stream().map(i->i.saleId).toList());
        // Development H2 does not run Flyway; old one-sale invoice headers remain readable.
        records.stream().filter(i->i.lineCount==1&&!itemsByInvoice.containsKey(i.id)).forEach(i->saleIds.add(i.saleId));
        var salesById=sales.findAllById(saleIds).stream().collect(Collectors.toMap(s->s.id,Function.identity()));
        records.stream().filter(i->i.lineCount==1&&!itemsByInvoice.containsKey(i.id)).forEach(i->{
            Sale legacy=salesById.get(i.saleId);
            if(legacy!=null)itemsByInvoice.put(i.id,List.of(InvoiceLine.legacy(i,legacy)));
        });
        LocalDate today=LocalDate.now(BUSINESS_ZONE);
        return records.stream().map(i->view(i,itemsByInvoice.getOrDefault(i.id,List.of()),salesById,today)).toList();
    }

    private static InvoiceView view(Invoice invoice,List<InvoiceLine> items,Map<Long,Sale> sales,LocalDate today){
        BigDecimal paid=ZERO, credited=ZERO, total=ZERO;
        for(var line:items){
            var sale=sales.get(line.saleId);
            if(sale==null||sale.paid==null||sale.credited==null||sale.paid.signum()<0||sale.credited.signum()<0
                    ||line.total.compareTo(sale.paid.add(sale.credited))<0)
                throw failure(HttpStatus.CONFLICT,"A linked sale payment ledger does not match its invoice line.");
            total=total.add(line.total); paid=paid.add(sale.paid); credited=credited.add(sale.credited);
        }
        if(items.size()!=invoice.lineCount||total.compareTo(invoice.total)!=0)
            throw failure(HttpStatus.CONFLICT,"Invoice lines are missing or do not match the issued total.");
        BigDecimal remaining=invoice.total.subtract(paid).subtract(credited);
        Status status=remaining.signum()==0?(credited.signum()>0?Status.CREDITED:Status.PAID)
                :paid.signum()>0?Status.PART_PAID:Status.OPEN;
        return new InvoiceView(invoice.id,invoice.number,invoice.saleId,invoice.saleReference,invoice.customerId,
                invoice.issuedDate,invoice.dueDate,invoice.subtotal,invoice.tax,invoice.total,paid,credited,remaining,
                status,remaining.signum()>0&&invoice.dueDate.isBefore(today),
                items.stream().map(l->{
                    var sale=sales.get(l.saleId);
                    return new InvoiceItem(l.saleId,l.saleReference,l.productId,l.quantity,l.subtotal,l.tax,l.total,
                            l.total.subtract(sale.paid).subtract(sale.credited),
                            l.itemName,l.itemSku,l.billedUnitPrice,l.billedDiscount);
                }).toList(),invoice.buyerName);
    }

    private static ResponseStatusException failure(HttpStatus status,String message){
        return new ResponseStatusException(status,message);
    }
}
