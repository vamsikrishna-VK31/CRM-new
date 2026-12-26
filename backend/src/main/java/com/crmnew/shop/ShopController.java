package com.crmnew.shop;

import com.crmnew.catalog.Product;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;

@RestController
@RequestMapping("/api")
@Transactional
public class ShopController {
    @PersistenceContext private EntityManager db;
    private final ObjectMapper json;
    public ShopController(ObjectMapper json) { this.json = json; }

    public record Item(Long id, String name, BigDecimal price) {}
    public record Line(@NotNull @Positive Long id, @Min(1) @Max(99) int quantity,
                       @NotNull @DecimalMin("0") BigDecimal price) {}
    public record Checkout(@NotNull UUID id, @NotBlank @Size(max=100) String customerName,
                           @NotNull @Pattern(regexp="[+]?[0-9]{7,15}") String phone,
                           @NotEmpty @Size(max=50) List<@NotNull @Valid Line> lines) {}
    public record Detail(Item item, int quantity) {}

    private Item item(Product p) {
        return new Item(p.id, p.name, p.unitPrice.multiply(BigDecimal.ONE.add(p.taxRate.movePointLeft(2)))
            .setScale(2, RoundingMode.HALF_UP));
    }

    @GetMapping("/shop/items")
    public List<Item> items() {
        return db.createQuery("select p from Product p where p.active=true and p.id in (select l.productId from Listing l) order by p.name,p.id", Product.class)
            .getResultStream().map(this::item).toList();
    }

    @GetMapping("/admin/shop/listings")
    public List<Long> listings() {
        return db.createQuery("select l.productId from Listing l", Long.class).getResultList();
    }

    @PutMapping("/admin/shop/listings/{id}")
    public void publish(@PathVariable long id, @RequestParam boolean visible) {
        var p = db.find(Product.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (p == null || (visible && !p.active)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var listing = db.find(Listing.class,id);
        if (visible && listing == null) {
            listing = new Listing();
            listing.productId = id;
            db.persist(listing);
        } else if (!visible && listing != null) db.remove(listing);
    }

    @PostMapping("/shop/orders")
    public Map<String,UUID> place(@Valid @RequestBody Checkout input) throws Exception {
        var details = new ArrayList<Detail>();
        var seen = new HashSet<Long>();
        for (var line : input.lines().stream().sorted(Comparator.comparing(Line::id)).toList()) {
            if (!seen.add(line.id())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            var p = db.find(Product.class,line.id(),LockModeType.PESSIMISTIC_READ);
            if (p == null || !p.active || db.find(Listing.class,p.id) == null ||
                    item(p).price().compareTo(line.price()) != 0)
                throw new ResponseStatusException(HttpStatus.CONFLICT);
            details.add(new Detail(item(p),line.quantity()));
        }
        String snapshot = json.writeValueAsString(details);
        var existing = db.find(ShopOrder.class,input.id());
        if (existing == null) {
            var order = new ShopOrder();
            order.id = input.id();
            order.placedAt = Instant.now();
            order.customerName = input.customerName().strip();
            order.phone = input.phone();
            order.snapshot = snapshot;
            db.persist(order);
        } else if (!existing.customerName.equals(input.customerName().strip()) ||
                   !existing.phone.equals(input.phone()) || !existing.snapshot.equals(snapshot))
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        return Map.of("id",input.id());
    }

    @GetMapping("/admin/shop/orders")
    public List<ShopOrder> inbox(@RequestParam(defaultValue="false") boolean reviewed,
                                 @RequestParam(defaultValue="0") int offset) {
        return db.createQuery("select o from ShopOrder o where o.reviewed=:state order by o.placedAt desc,o.id", ShopOrder.class)
            .setParameter("state",reviewed).setFirstResult(Math.max(offset,0)).setMaxResults(25).getResultList();
    }

    @PutMapping("/admin/shop/orders/{id}")
    public void review(@PathVariable UUID id, @RequestParam boolean reviewed) {
        var order = db.find(ShopOrder.class,id);
        if (order == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        order.reviewed = reviewed;
    }
}
