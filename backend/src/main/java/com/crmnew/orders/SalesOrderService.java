package com.crmnew.orders;

import com.crmnew.catalog.Product;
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
    public record Items(@NotNull @Positive Long productId, @Min(1) @Max(1_000_000_000) long quantity) {}
    public record QuoteRequest(@NotNull @Positive Long customerId, @NotBlank @Size(max = 80) String warehouse,
                               @NotEmpty @Size(max = 30) List<@NotNull @Valid Items> lines) {}
    public record OrderSummary(long id, String reference, long customerId, String warehouse, State state,
                               BigDecimal subtotal, BigDecimal tax, BigDecimal total, Instant createdAt, Instant updatedAt) {}
    public record LineView(long id, int lineNumber, long productId, String sku, String productName, long quantity,
                           BigDecimal unitPrice, BigDecimal taxRate, BigDecimal subtotal, BigDecimal tax, BigDecimal total, Long postedSaleId) {}
    public record OrderDetail(OrderSummary order, List<LineView> lines) {}
    public record OrderPage(List<OrderSummary> content, int number, int size, long totalElements, int totalPages) {}

    public enum Action { APPROVE, ORDER, DELIVER, CANCEL }
    private static final BigDecimal MONEY_ZERO = new BigDecimal("0.00");
    private final SalesOrderRepository orders;
    private final SalesOrderLineRepository lines;
    private final ContactRepository contacts;
    private final ProductRepository products;
    private final SaleService sales;

    public SalesOrderService(SalesOrderRepository orders, SalesOrderLineRepository lines, ContactRepository contacts,
                             ProductRepository products, SaleService sales) {
        this.orders = orders;
        this.lines = lines;
        this.contacts = contacts;
        this.products = products;
        this.sales = sales;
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
        var locked = lockProducts(itemIds);
        var order = new SalesOrder();
        order.customerId = request.customerId();
        order.warehouse = request.warehouse().strip().toUpperCase(Locale.ROOT);
        if (order.warehouse.length() > 80) throw fail(BAD_REQUEST, "Normalized warehouse exceeds 80 characters.");
        order.state = State.QUOTATION;
        order.createdAt = Instant.now();
        order.updatedAt = order.createdAt;
        order.createdBy = actor;
        order.updatedBy = actor;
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
            line.subtotal = money(p.unitPrice.multiply(BigDecimal.valueOf(line.quantity)));
            line.tax = money(line.subtotal.multiply(p.taxRate).movePointLeft(2));
            line.total = money(line.subtotal.add(line.tax));
            order.subtotal = money(order.subtotal.add(line.subtotal));
            order.tax = money(order.tax.add(line.tax));
            order.total = money(order.total.add(line.total));
            quotedLines.add(line);
        }
        orders.saveAndFlush(order);
        for (var line : quotedLines) line.orderId = order.id;
        lines.saveAllAndFlush(quotedLines);
        return toDetail(order, quotedLines);
    }

    @Transactional
    public OrderDetail transition(long id, Action action, String actor) {
        var order = orders.lockById(id).orElseThrow(() -> fail(NOT_FOUND, "Order not found."));
        var orderLines = lines.findByOrderIdOrderByLineNumberAsc(id);
        State next = switch (action) {
            case APPROVE -> require(order.state, State.QUOTATION, State.APPROVED);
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
            Sale posted = sales.post(new SaleService.SaleInput(reference, order.customerId, line.productId,
                    order.warehouse, line.quantity), actor);
            if (line.total.compareTo(posted.total) != 0 || line.tax.compareTo(posted.tax) != 0
                    || line.subtotal.compareTo(posted.subtotal) != 0 || line.unitCost.compareTo(posted.unitCost) != 0) {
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
                line.productId, line.sku, line.productName, line.quantity, line.unitPrice, line.taxRate,
                line.subtotal, line.tax, line.total, line.postedSaleId)).toList());
    }

    private OrderSummary summarize(SalesOrder order) {
        return new OrderSummary(order.id, String.format(Locale.ROOT, "ORD-%08d", order.id), order.customerId, order.warehouse,
                order.state, order.subtotal, order.tax, order.total, order.createdAt, order.updatedAt);
    }

    private static ResponseStatusException fail(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
}
