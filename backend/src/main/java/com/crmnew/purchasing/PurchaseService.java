package com.crmnew.purchasing;

import com.crmnew.catalog.CatalogService;
import com.crmnew.catalog.Product;
import com.crmnew.catalog.ProductRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class PurchaseService {
    public record VendorInput(@NotBlank @Size(max = 60) String code, @NotBlank @Size(max = 180) String name,
                              @Email @Size(max = 255) String email, @Size(max = 50) String phone) {}
    public record LineInput(@NotNull @Positive Long productId, @Positive @Max(1_000_000L) long quantity,
                             @NotNull @DecimalMin("0") @Digits(integer = 17, fraction = 2) BigDecimal unitCost) {}
    public record OrderInput(@NotBlank @Size(max = 80) String reference,
                              @NotNull @Positive Long vendorId, @NotBlank @Size(max = 80) String warehouse,
                              @NotEmpty @Size(max = 50) List<@NotNull @Valid LineInput> lines) {}

    public record VendorView(long id, Long version, String code, String name, String email, String phone) {}
    public record OrderSummary(long id, String reference, long vendorId, String vendor, String warehouse, String status,
                               BigDecimal subtotal, Instant createdAt, Instant orderedAt, Instant receivedAt) {}
    public record LineView(long productId, String sku, String product, long quantity, BigDecimal unitCost,
                           long returnedQuantity, long returnableQuantity) {}
    public record OrderDetail(OrderSummary order, List<LineView> lines) {}

    private final VendorRepository vendors;
    private final PurchaseOrderRepository orders;
    private final ProductRepository products;
    private final CatalogService catalog;
    private final PurchaseReturnService returns;

    public PurchaseService(VendorRepository vendors, PurchaseOrderRepository orders, ProductRepository products, CatalogService catalog, PurchaseReturnService returns) {
        this.vendors = vendors;
        this.orders = orders;
        this.products = products;
        this.catalog = catalog;
        this.returns = returns;
    }

    public Page<VendorView> vendors(int page, int size) {
        return vendors.findAll(page(page, size, Sort.by("name").ascending().and(Sort.by("id").ascending())))
            .map(PurchaseService::view);
    }

    @Transactional
    public VendorView createVendor(VendorInput input) {
        String code = normalized(input.code());
        if (vendors.existsByCode(code)) throw conflict("Vendor code already exists");
        Vendor v = new Vendor();
        v.code = code;
        v.name = input.name().trim();
        v.email = optional(input.email());
        v.phone = optional(input.phone());
        try {
            return view(vendors.saveAndFlush(v));
        } catch (DataIntegrityViolationException ex) {
            throw conflict("Vendor code already exists");
        }
    }

    public Page<OrderSummary> orders(int page, int size) {
        return orders.findAll(page(page, size, Sort.by("id").descending())).map(PurchaseService::summary);
    }

    public OrderDetail detail(long id) {
        return detail(orders.findById(id).orElseThrow(() -> notFound("Purchase order")));
    }

    @Transactional
    public OrderDetail draft(OrderInput input, String actor) {
        String reference = normalized(input.reference());
        if (orders.existsByReference(reference)) throw conflict("Purchase reference already exists");
        var vendor = vendors.findById(input.vendorId()).orElseThrow(() -> notFound("Vendor"));

        Set<Long> ids = new HashSet<>();
        for (LineInput line : input.lines()) {
            if (!ids.add(line.productId())) throw invalid("Combine duplicate products into a single line");
        }
        Map<Long, Product> found = new HashMap<>();
        products.findAllById(ids).forEach(product -> found.put(product.id, product));

        PurchaseOrder order = new PurchaseOrder();
        order.reference = reference;
        order.vendor = vendor;
        order.warehouse = normalized(input.warehouse());
        order.status = PurchaseOrder.Status.DRAFT;
        order.createdBy = actor;
        order.createdAt = Instant.now();
        BigDecimal subtotal = BigDecimal.ZERO;
        for (LineInput line : input.lines()) {
            Product product = found.get(line.productId());
            if (product == null) throw notFound("Product");
            if (!product.active) throw conflict("Only active products may be ordered");
            PurchaseLine row = new PurchaseLine();
            row.order = order;
            row.product = product;
            row.productId = product.id;
            row.sku = product.sku;
            row.productName = product.name;
            row.quantity = line.quantity();
            row.unitCost = line.unitCost().setScale(2, RoundingMode.UNNECESSARY);
            subtotal = subtotal.add(row.unitCost.multiply(BigDecimal.valueOf(row.quantity)));
            order.lines.add(row);
        }
        if (subtotal.precision() > 19) throw invalid("Purchase subtotal exceeds the permitted amount");
        order.subtotal = subtotal;
        try {
            return detail(orders.saveAndFlush(order));
        } catch (DataIntegrityViolationException ex) {
            throw conflict("Purchase reference already exists");
        }
    }

    @Transactional
    public OrderDetail order(long id) {
        PurchaseOrder order = locked(id);
        if (order.status != PurchaseOrder.Status.DRAFT) throw conflict("Only drafts may be marked ordered");
        order.status = PurchaseOrder.Status.ORDERED;
        order.orderedAt = Instant.now();
        return detail(order);
    }

    @Transactional
    public OrderDetail receive(long id, String actor) {
        PurchaseOrder order = locked(id);
        if (order.status != PurchaseOrder.Status.ORDERED) throw conflict("Only ordered purchases may be received");
        // A deterministic order for product locks prevents overlapping multi-line receipts from deadlocking.
        var lines = order.lines.stream().sorted(Comparator.comparing(line -> line.productId)).toList();
        for (PurchaseLine line : lines) {
            catalog.move(new CatalogService.StockInput(line.productId, order.warehouse, line.quantity,
                CatalogService.Direction.IN, "PURCHASE:" + order.id), actor);
        }
        order.receivedBy = actor;
        order.receivedAt = Instant.now();
        order.status = PurchaseOrder.Status.RECEIVED;
        return detail(order);
    }

    private PurchaseOrder locked(long id) {
        return orders.lockById(id).orElseThrow(() -> notFound("Purchase order"));
    }

    private static VendorView view(Vendor v) {
        return new VendorView(v.id, v.version, v.code, v.name, v.email, v.phone);
    }

    private static OrderSummary summary(PurchaseOrder p) {
        Vendor v = (Vendor) org.hibernate.Hibernate.unproxy(p.vendor);
        return new OrderSummary(p.id, p.reference, v.id, v.name, p.warehouse, p.status.name(),
            p.subtotal, p.createdAt, p.orderedAt, p.receivedAt);
    }

    private OrderDetail detail(PurchaseOrder p) {
        boolean received = p.status == PurchaseOrder.Status.RECEIVED;
        Map<Long, Long> returned = received ? returns.quantities(p.id) : Map.of();
        return new OrderDetail(summary(p), p.lines.stream().map(l -> {
            long done = returned.getOrDefault(l.productId, 0L);
            return new LineView(l.productId, l.sku, l.productName, l.quantity, l.unitCost, done,
                received ? l.quantity - done : 0);
        }).toList());
    }

    private static Pageable page(int page, int size, Sort sort) {
        if (page < 0 || size < 1 || size > 100) throw invalid("Invalid page");
        return PageRequest.of(page, size, sort);
    }
    private static String normalized(String value) { return value.trim().toUpperCase(Locale.ROOT); }
    private static String optional(String value) { return value == null || value.isBlank() ? null : value.trim(); }
    private static ResponseStatusException invalid(String reason) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason); }
    private static ResponseStatusException conflict(String reason) { return new ResponseStatusException(HttpStatus.CONFLICT, reason); }
    private static ResponseStatusException notFound(String label) { return new ResponseStatusException(HttpStatus.NOT_FOUND, label + " not found"); }
}
