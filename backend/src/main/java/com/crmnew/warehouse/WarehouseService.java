package com.crmnew.warehouse;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.util.Locale;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class WarehouseService {
    public record WarehouseInput(@NotBlank @Size(max = 80) String code, @NotBlank @Size(max = 180) String name,
        @NotBlank @Size(max = 255) String location, @Size(max = 180) String contactName,
        @Email @Size(max = 255) String contactEmail, boolean active, Long version) {}
    public record WarehouseView(String code, String name, String location, String contactName,
        String contactEmail, boolean active, Long version) {}
    public record BalanceRow(long productId, String sku, String product, boolean active, long quantity,
        BigDecimal unitCost, BigDecimal valuation) {}
    public record Balances(String code, boolean registered, Page<BalanceRow> stock) {}

    private final WarehouseRepository warehouses;
    private final WarehouseStockQueries stock;

    public WarehouseService(WarehouseRepository warehouses, WarehouseStockQueries stock) {
        this.warehouses = warehouses;
        this.stock = stock;
    }

    public Page<WarehouseView> list(String status, int page, int size) {
        Pageable paging = sortedPage(page, size);
        return switch (status) {
            case "all" -> warehouses.findAll(paging).map(WarehouseService::view);
            case "active" -> warehouses.findByActive(true, paging).map(WarehouseService::view);
            case "inactive" -> warehouses.findByActive(false, paging).map(WarehouseService::view);
            default -> throw error(HttpStatus.BAD_REQUEST, "Unknown warehouse status");
        };
    }

    public Page<String> unregistered(int page, int size) {
        return stock.unregistered(sortedPage(page, size));
    }

    public Balances balances(String code, int page, int size) {
        String normalized = code(code);
        boolean registered = warehouses.existsById(normalized);
        if (!registered && !stock.recorded(normalized)) throw error(HttpStatus.NOT_FOUND, "Warehouse code is not in use");
        return new Balances(normalized, registered, stock.balances(normalized, sortedPage(page, size)));
    }

    @Transactional
    public WarehouseView create(WarehouseInput input) {
        String normalized = code(input.code());
        if (warehouses.existsById(normalized)) throw error(HttpStatus.CONFLICT, "Warehouse code already registered");
        Warehouse warehouse = new Warehouse();
        warehouse.code = normalized;
        apply(warehouse, input);
        try {
            return view(warehouses.saveAndFlush(warehouse));
        } catch (DataIntegrityViolationException ex) {
            throw error(HttpStatus.CONFLICT, "Warehouse code already registered");
        }
    }

    @Transactional
    public WarehouseView update(WarehouseInput input) {
        Warehouse warehouse = warehouses.findById(code(input.code()))
            .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "Warehouse not found"));
        if (input.version() == null || !input.version().equals(warehouse.version)) {
            throw error(HttpStatus.CONFLICT, "Warehouse was updated; reload its current details");
        }
        apply(warehouse, input);
        try {
            return view(warehouses.saveAndFlush(warehouse));
        } catch (OptimisticLockingFailureException ex) {
            throw error(HttpStatus.CONFLICT, "Warehouse was updated; reload its current details");
        }
    }

    /** Strict warehouse check for identified intake; legacy bulk movements do not call it. */
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void requireActiveForReceipt(String value){
        var warehouse=warehouses.lockForRead(code(value))
            .orElseThrow(()->error(HttpStatus.CONFLICT,"Tracked receipts require a registered warehouse"));
        if(!warehouse.active)throw error(HttpStatus.CONFLICT,"Tracked receipts require an active warehouse");
    }

    private static void apply(Warehouse w, WarehouseInput input) {
        w.name = input.name().trim();
        w.location = input.location().trim();
        w.contactName = optional(input.contactName());
        w.contactEmail = optional(input.contactEmail());
        w.active = input.active();
    }
    private static WarehouseView view(Warehouse w) {
        return new WarehouseView(w.code, w.name, w.location, w.contactName, w.contactEmail, w.active, w.version);
    }
    private static String optional(String raw) { return raw == null || raw.isBlank() ? null : raw.trim(); }
    private static String code(String raw) {
        if (raw == null || raw.isBlank()) throw error(HttpStatus.BAD_REQUEST, "Warehouse code is required");
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (normalized.length() > 80 || normalized.codePoints().anyMatch(Character::isISOControl)) {
            throw error(HttpStatus.BAD_REQUEST, "Invalid warehouse code");
        }
        return normalized;
    }
    private static Pageable sortedPage(int page, int size) {
        if (page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE)
            throw error(HttpStatus.BAD_REQUEST, "Invalid page");
        return PageRequest.of(page, size, Sort.by("code"));
    }
    private static ResponseStatusException error(HttpStatus status, String reason) {
        return new ResponseStatusException(status, reason);
    }
}
