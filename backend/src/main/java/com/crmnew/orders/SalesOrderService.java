package com.crmnew.orders;

import com.crmnew.catalog.Product;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.crmnew.catalog.ProductRepository;
import com.crmnew.contacts.Contact;
import com.crmnew.contacts.ContactRepository;
import com.crmnew.sales.Sale;
import com.crmnew.sales.SaleService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.math.*;
import java.time.Instant;
import java.util.*;
import static com.crmnew.orders.SalesOrder.State;
import static org.springframework.http.HttpStatus.*;

@Service
public class SalesOrderService {
    public record Items(@NotNull @Positive Long productId, @Min(1) @Max(1_000_000_000) long quantity,
                        @DecimalMin("0.00") @Digits(integer=17,fraction=2) BigDecimal discount) {
        public Items(Long productId,long quantity){this(productId,quantity,null);}
    }
    public record QuoteRequest(@NotNull @Positive Long customerId, @NotBlank @Size(max = 80) String warehouse,
                               @NotEmpty @Size(max = 30) List<@NotNull @Valid Items> lines) {}
    public record ReviseRequest(@NotNull @PositiveOrZero Long version, @NotNull @Positive Long customerId,
                                @NotBlank @Size(max=80) String warehouse,
                                @NotEmpty @Size(max=30) List<@NotNull @Valid Items> lines) {}
    public record ApprovalRequest(@NotNull @PositiveOrZero Long version) {}
    public record OrderSummary(long id, Long version, int revisionNumber, String reference, long customerId, String warehouse, State state,
                               BigDecimal subtotal, BigDecimal tax, BigDecimal total, Instant createdAt, Instant updatedAt) {}
    public record LineView(long id, int lineNumber, long productId, String sku, String productName, long quantity,
                           BigDecimal unitPrice, BigDecimal taxRate, BigDecimal discount, BigDecimal subtotal, BigDecimal tax, BigDecimal total, Long postedSaleId) {}
    public record OrderDetail(OrderSummary order, List<LineView> lines) {}
    public record OrderPage(List<OrderSummary> content, int number, int size, long totalElements, int totalPages) {}

    public record RevisionView(long id,int revisionNumber,long orderVersion,Instant recordedAt,String recordedBy,OrderDetail snapshot) {}
    public record RevisionPage(List<RevisionView> content,int number,int size,long totalElements,int totalPages) {}
    private record StoredSnapshot(OrderDetail detail,List<BigDecimal> originalUnitCosts) {}
    public enum Action { ORDER, DELIVER, CANCEL }
    private static final BigDecimal MONEY_ZERO = new BigDecimal("0.00");
    private final SalesOrderRepository orders;
    private final SalesOrderLineRepository lines;
    private final ContactRepository contacts;
    private final ProductRepository products;
    private final SaleService sales;
    private final QuoteRevisionRepository revisions;
    private final ObjectMapper mapper;

    public SalesOrderService(SalesOrderRepository orders, SalesOrderLineRepository lines, ContactRepository contacts,
                             ProductRepository products, SaleService sales, QuoteRevisionRepository revisions, ObjectMapper mapper) {
        this.orders = orders;
        this.lines = lines;
        this.contacts = contacts;
        this.products = products;
        this.sales = sales;
        this.revisions = revisions;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public OrderPage list(int page, int size) {
        if (page < 0 || size < 1 || size > 100) throw fail(BAD_REQUEST, "Use a non-negative page and size from 1 to 100.");
        var result = orders.findAll(PageRequest.of(page, size, Sort.by("id").descending()));
        return new OrderPage(result.stream().map(this::summarize).toList(), page, size, result.getTotalElements(), result.getTotalPages());
    }

    @Transactional(readOnly = true)
    public OrderDetail get(long id) {
        return detail(orders.findById(id).orElseThrow(() -> fail(NOT_FOUND, "Order not found.")));
    }

    @Transactional
    public OrderDetail quote(QuoteRequest request, String actor) {
        var locked = validate(request);
        var order = new SalesOrder();
        order.state = State.QUOTATION;
        order.createdAt = instant();
        order.updatedAt = order.createdAt;
        order.createdBy = actor;
        order.updatedBy = actor;
        var quotedLines = applyQuote(order, request, locked);
        orders.saveAndFlush(order);
        persistLines(order, quotedLines);
        var detail = toDetail(order, quotedLines);
        capture(order,detail,quotedLines,actor,order.createdAt);
        return detail;
    }

    @Transactional
    public OrderDetail revise(long id,ReviseRequest request,String actor) {
        var order = lockOrder(id);
        require(order.state,State.QUOTATION,State.QUOTATION);
        checkVersion(order,request.version());
        var prior = lines.findByOrderIdOrderByLineNumberAsc(id);
        if(prior.isEmpty() || prior.stream().anyMatch(line -> line.postedSaleId != null))
            throw fail(CONFLICT,"The draft lines cannot be replaced.");
        var quoteRequest = new QuoteRequest(request.customerId(),request.warehouse(),request.lines());
        var locked = validate(quoteRequest);
        ensureSnapshot(order,prior);
        var replacement = applyQuote(order,quoteRequest,locked);
        order.revisionNumber++;
        order.updatedAt=instant();
        order.updatedBy=actor;
        orders.saveAndFlush(order);
        lines.deleteAll(prior);
        lines.flush();
        persistLines(order,replacement);
        var revised=toDetail(order,replacement);
        capture(order,revised,replacement,actor,order.updatedAt);
        return revised;
    }

    @Transactional
    public OrderDetail approve(long id,ApprovalRequest request,String actor){
        var order=lockOrder(id);
        require(order.state,State.QUOTATION,State.APPROVED);
        checkVersion(order,request.version());
        var orderLines=lines.findByOrderIdOrderByLineNumberAsc(id);
        if(orderLines.isEmpty())throw fail(CONFLICT,"The original quotation lines are unavailable.");
        ensureSnapshot(order,orderLines);
        order.state=State.APPROVED;
        order.updatedAt=instant();
        order.updatedBy=actor;
        orders.saveAndFlush(order);
        return toDetail(order,orderLines);
    }

    @Transactional(readOnly=true)
    public RevisionPage revisionHistory(long id,int page,int size) {
        if (page < 0 || size < 1 || size > 25) throw fail(BAD_REQUEST, "Use a non-negative page and size from 1 to 25.");
        if(!orders.existsById(id))throw fail(NOT_FOUND,"Order not found.");
        var result=revisions.findByOrderId(id,PageRequest.of(page,size,Sort.by("revisionNumber").descending()));
        var content=result.stream().map(r -> new RevisionView(r.id,r.revisionNumber,r.orderVersion,
                r.recordedAt,r.recordedBy,readSnapshot(r.snapshotJson))).toList();
        return new RevisionPage(content,page,size,result.getTotalElements(),result.getTotalPages());
    }

    private SalesOrder lockOrder(long id){
        return orders.lockById(id).orElseThrow(()->fail(NOT_FOUND,"Order not found."));
    }

    private void checkVersion(SalesOrder order,Long version){
        if(version==null || version<0)throw fail(BAD_REQUEST,"The reviewed quotation version is required.");
        if(!version.equals(order.version))throw fail(CONFLICT,"The quotation changed. Reopen and review the latest revision first.");
    }

    private void ensureSnapshot(SalesOrder order,List<SalesOrderLine> orderLines){
        if(!revisions.existsByOrderIdAndRevisionNumber(order.id,order.revisionNumber)){
            // Pre-migration quotations get their known baseline captured before approval or replacement.
            capture(order,toDetail(order,orderLines),orderLines,order.updatedBy,order.updatedAt);
        }
    }

    private void capture(SalesOrder order,OrderDetail snapshot,List<SalesOrderLine> quoteLines,String actor,Instant recordedAt) {
        var revision=new QuoteRevision();
        revision.orderId=order.id;
        revision.revisionNumber=order.revisionNumber;
        revision.orderVersion=order.version;
        revision.recordedAt=recordedAt;
        revision.recordedBy=actor;
        try{revision.snapshotJson=mapper.writeValueAsString(new StoredSnapshot(snapshot,quoteLines.stream().map(line->line.unitCost).toList()));}
        catch(JsonProcessingException e){throw new IllegalStateException("Could not encode quotation snapshot",e);}
        if(revision.snapshotJson.length()>100000)throw fail(BAD_REQUEST,"Quotation snapshot exceeds the supported size.");
        revisions.saveAndFlush(revision);
    }

    private OrderDetail readSnapshot(String raw){
        try{return mapper.readValue(raw,StoredSnapshot.class).detail();}
        catch(JsonProcessingException e){throw new IllegalStateException("Could not read quotation snapshot",e);}
    }

    private Map<Long,Product> validate(QuoteRequest request){
        if (request.customerId() == null || request.customerId() < 1 || request.warehouse() == null
                || request.warehouse().isBlank() || request.warehouse().length() > 80 || request.lines() == null
                || request.lines().isEmpty() || request.lines().size() > 30) {
            throw fail(BAD_REQUEST, "Enter a customer, warehouse and 1–30 lines.");
        }
        var itemIds = new HashSet<Long>();
        for (var item : request.lines()) {
            if (item == null || item.productId() == null || item.productId() < 1 || item.quantity() < 1 || item.quantity() > 1_000_000_000) {
                throw fail(BAD_REQUEST, "Each line needs a product ID and a valid quantity.");
            }
            if (!itemIds.add(item.productId())) throw fail(BAD_REQUEST, "Combine repeated products into one line.");
        }
        lockCustomer(request.customerId());
        return lockProducts(itemIds);
    }

    private List<SalesOrderLine> applyQuote(SalesOrder order,QuoteRequest request,Map<Long,Product> locked){
        order.customerId = request.customerId();
        order.warehouse = request.warehouse().strip().toUpperCase(Locale.ROOT);
        if (order.warehouse.length() > 80) throw fail(BAD_REQUEST, "Normalized warehouse exceeds 80 characters.");
        order.subtotal = MONEY_ZERO;
        order.tax = MONEY_ZERO;
        order.total = MONEY_ZERO;
        var quotedLines = new ArrayList<SalesOrderLine>();
        for (Items item : request.lines()) {
            Product p = locked.get(item.productId());
            var line = new SalesOrderLine();
            line.lineNumber = quotedLines.size() + 1;
            line.productId = p.id;
            line.sku = p.sku;
            line.productName = p.name;
            line.quantity = item.quantity();
            line.unitPrice = p.unitPrice;
            line.unitCost = p.unitCost;
            line.taxRate = p.taxRate;
            BigDecimal lineGross = money(p.unitPrice.multiply(BigDecimal.valueOf(line.quantity)));
            BigDecimal discount=item.discount()==null ? MONEY_ZERO : item.discount();
            if(discount.signum()<0||discount.scale()>2||discount.compareTo(lineGross)>0)
                throw fail(BAD_REQUEST,"Line discount must be non-negative, at most two decimals, and cannot exceed the catalogue subtotal.");
            line.discount=money(discount);
            line.subtotal=lineGross.subtract(line.discount);
            line.tax = money(line.subtotal.multiply(p.taxRate).movePointLeft(2));
            line.total = money(line.subtotal.add(line.tax));
            order.subtotal = money(order.subtotal.add(line.subtotal));
            order.tax = money(order.tax.add(line.tax));
            order.total = money(order.total.add(line.total));
            quotedLines.add(line);
        }
        return quotedLines;
    }

    private void persistLines(SalesOrder order,List<SalesOrderLine> quotedLines) {
        for (var line : quotedLines) line.orderId = order.id;
        lines.saveAllAndFlush(quotedLines);
    }

    private Instant instant(){return Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);}

    @Transactional
    public OrderDetail transition(long id, Action action, String actor) {
        var order = orders.lockById(id).orElseThrow(() -> fail(NOT_FOUND, "Order not found."));
        var orderLines = lines.findByOrderIdOrderByLineNumberAsc(id);
        State next = switch (action) {
            case ORDER -> require(order.state, State.APPROVED, State.ORDERED);
            case DELIVER -> {
                require(order.state, State.ORDERED, State.DELIVERED);
                deliver(order, orderLines, actor);
                yield State.DELIVERED;
            }
            case CANCEL -> {
                if (order.state == State.DELIVERED || order.state == State.CANCELLED) {
                    throw fail(CONFLICT, "Only a not-yet-delivered order can be cancelled.");
                }
                yield State.CANCELLED;
            }
        };
        order.state = next;
        order.updatedAt = Instant.now();
        order.updatedBy = actor;
        orders.saveAndFlush(order);
        return toDetail(order, orderLines);
    }

    private void deliver(SalesOrder order, List<SalesOrderLine> orderLines, String actor) {
        if (orderLines.isEmpty() || orderLines.stream().anyMatch(line -> line.postedSaleId != null)) {
            throw fail(CONFLICT, "Order line records are not available for delivery.");
        }
        // Follow existing SaleService lock order: customer first, then products in increasing ID order.
        lockCustomer(order.customerId);
        var locked = lockProducts(orderLines.stream().map(line -> line.productId).toList());
        for (var line : orderLines) {
            Product p = locked.get(line.productId);
            if (p.unitPrice.compareTo(line.unitPrice) != 0 || p.unitCost.compareTo(line.unitCost) != 0
                    || p.taxRate.compareTo(line.taxRate) != 0) {
                throw fail(CONFLICT, "Quoted price, cost or tax changed for " + line.sku + ". Cancel and quote again to continue.");
            }
        }
        for (var line : orderLines) {
            String reference = String.format(Locale.ROOT, "CRMORD:%d:%d", order.id, line.lineNumber);
            Sale posted = sales.postQuoted(new SaleService.SaleInput(reference, order.customerId, line.productId,
                    order.warehouse, line.quantity), line.discount, actor);
            if (line.total.compareTo(posted.total) != 0 || line.tax.compareTo(posted.tax) != 0
                    || line.subtotal.compareTo(posted.subtotal) != 0 || line.unitCost.compareTo(posted.unitCost) != 0
                    || line.discount.compareTo(posted.discount) != 0) {
                throw fail(CONFLICT, "Posted sale amounts do not match the quote; delivery was not recorded.");
            }
            line.postedSaleId = posted.id;
        }
        lines.saveAllAndFlush(orderLines);
    }

    private void lockCustomer(long id) {
        contacts.lockByIdAndKind(id, Contact.Kind.CUSTOMER).orElseThrow(() -> fail(NOT_FOUND, "Customer not found."));
    }

    private Map<Long, Product> lockProducts(Collection<Long> ids) {
        var result = new HashMap<Long, Product>();
        for (long id : ids.stream().sorted().toList()) {
            Product product = products.lockById(id).orElseThrow(() -> fail(NOT_FOUND, "Product #" + id + " was not found."));
            if (!product.active) throw fail(CONFLICT, "Product " + product.sku + " is inactive.");
            result.put(id, product);
        }
        return result;
    }

    private BigDecimal money(BigDecimal input) {
        BigDecimal result = input.setScale(2, RoundingMode.HALF_UP);
        if (result.precision() > 19) throw fail(BAD_REQUEST, "The quotation amount exceeds the supported range.");
        return result;
    }

    private State require(State state, State expected, State next) {
        if (state != expected) throw fail(CONFLICT, "This order must be " + expected + " before " + next + ".");
        return next;
    }

    private OrderDetail detail(SalesOrder order) {
        return toDetail(order, lines.findByOrderIdOrderByLineNumberAsc(order.id));
    }

    private OrderDetail toDetail(SalesOrder order, List<SalesOrderLine> items) {
        return new OrderDetail(summarize(order), items.stream().map(line -> new LineView(line.id, line.lineNumber,
                line.productId, line.sku, line.productName, line.quantity, line.unitPrice, line.taxRate, line.discount,
                line.subtotal, line.tax, line.total, line.postedSaleId)).toList());
    }

    private OrderSummary summarize(SalesOrder order) {
        return new OrderSummary(order.id, order.version, order.revisionNumber, String.format(Locale.ROOT, "ORD-%08d", order.id), order.customerId, order.warehouse,
                order.state, order.subtotal, order.tax, order.total, order.createdAt, order.updatedAt);
    }

    private static ResponseStatusException fail(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
}
