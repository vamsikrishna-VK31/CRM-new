package com.crmnew.warehouse;

import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

@Repository
class WarehouseStockQueries {
    private static final String NOT_REGISTERED =
        " from StockMovement m where not exists (select w.code from Warehouse w where w.code=m.warehouse)";
    private final EntityManager entityManager;

    WarehouseStockQueries(EntityManager entityManager) { this.entityManager = entityManager; }

    Page<String> unregistered(Pageable page) {
        long total = entityManager.createQuery("select count(distinct m.warehouse)" + NOT_REGISTERED, Long.class)
            .getSingleResult();
        List<String> codes = entityManager.createQuery(
                "select distinct m.warehouse" + NOT_REGISTERED + " order by m.warehouse", String.class)
            .setFirstResult((int) page.getOffset()).setMaxResults(page.getPageSize()).getResultList();
        return new PageImpl<>(codes, page, total);
    }

    boolean recorded(String code) {
        return !entityManager.createQuery("select m.id from StockMovement m where m.warehouse=:code", Long.class)
            .setParameter("code", code).setMaxResults(1).getResultList().isEmpty();
    }

    Page<WarehouseService.BalanceRow> balances(String code, Pageable page) {
        // Only postable products are in the catalog. Retain historical balances even for inactive products.
        String grouped = """
            from StockMovement m join Product p on p.id=m.productId
            where m.warehouse=:code
            group by p.id,p.sku,p.name,p.unitCost,p.active
            having sum(m.quantity)<>0
            """;
        var rows = entityManager.createQuery(
                "select p.id,p.sku,p.name,p.active,p.unitCost,sum(m.quantity) " + grouped + " order by p.name,p.id",
                Object[].class).setParameter("code", code)
            .setFirstResult((int) page.getOffset()).setMaxResults(page.getPageSize()).getResultList();
        // A CTE-style derived table is useful here: retain the exact grouped non-zero count.
        long total = entityManager.createQuery("""
            select count(*) from (
                select distinct p.id as productId
                from StockMovement m join Product p on p.id=m.productId
                where m.warehouse=:code
                group by p.id
                having sum(m.quantity)<>0
            ) balances
            """, Long.class).setParameter("code", code).getSingleResult();
        var mapped = rows.stream().map(row -> {
            long quantity = ((Number) row[5]).longValue();
            BigDecimal cost = (BigDecimal) row[4];
            return new WarehouseService.BalanceRow((Long) row[0], (String) row[1], (String) row[2],
                (Boolean) row[3], quantity, cost, cost.multiply(BigDecimal.valueOf(quantity)));
        }).toList();
        return new PageImpl<>(mapped, page, total);
    }
}
