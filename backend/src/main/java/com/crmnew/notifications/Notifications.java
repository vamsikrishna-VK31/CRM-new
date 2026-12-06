package com.crmnew.notifications;

import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class Notifications {
    record Alert(String key, String type, String severity, String title, String detail,
                 LocalDate dueDate, boolean read) {
        Alert withRead(boolean read) { return new Alert(key, type, severity, title, detail, dueDate, read); }
    }
    record Inbox(List<Alert> alerts, int unreadInPreview, int previewLimitPerSource) {}
    private static final int LIMIT = 20;
    private static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");
    private final EntityManager db;
    private final NotificationReadRepository markers;

    Notifications(EntityManager db, NotificationReadRepository markers) {
        this.db = db;
        this.markers = markers;
    }

    @Transactional(readOnly = true)
    Inbox read(String username) {
        var alerts = current();
        Set<String> read = alerts.isEmpty() ? Set.of() : markers.findByUsernameAndAlertKeyIn(username,
                alerts.stream().map(Alert::key).toList()).stream().map(r -> r.alertKey).collect(Collectors.toSet());
        return new Inbox(alerts.stream().map(a -> a.withRead(read.contains(a.key()))).toList(), alerts.size() - read.size(), LIMIT);
    }

    @Transactional
    void markRead(String username, String key) {
        if (markers.existsByUsernameAndAlertKey(username, key)) return;
        if (current().stream().noneMatch(a -> key.equals(a.key()))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Alert is no longer in the inbox");
        }
        var marker = new NotificationRead();
        marker.username = username;
        marker.alertKey = key;
        marker.readAt = Instant.now();
        markers.saveAndFlush(marker);
    }

    @Transactional(readOnly = true)
    boolean isRead(String username, String key) {
        return markers.existsByUsernameAndAlertKey(username, key);
    }

    private List<Alert> current() {
        LocalDate today = LocalDate.now(ZONE);
        List<Alert> alerts = new ArrayList<>();
        db.createQuery("""
                select p.id,p.name,p.sku,p.reorderLevel,p.version,coalesce(sum(m.quantity),0),coalesce(max(m.id),0)
                from Product p left join StockMovement m on m.productId=p.id
                where p.active=true group by p.id,p.name,p.sku,p.reorderLevel,p.version
                having coalesce(sum(m.quantity),0)<=p.reorderLevel
                order by coalesce(sum(m.quantity),0),p.id
                """, Object[].class).setMaxResults(LIMIT).getResultList().forEach(r -> {
            long units = ((Number) r[5]).longValue();
            alerts.add(new Alert(key("stock", r[0], r[4], r[6]), "LOW_STOCK", units <= 0 ? "critical" : "warning",
                    r[1] + (units <= 0 ? " is out of stock" : " is low on stock"),
                    "SKU " + r[2] + " · " + units + " units available · Reorder level " + r[3], null, false));
        });
        db.createQuery("""
                select t.id,t.title,t.dueDate,t.version from CrmTask t
                where t.state=OPEN and t.dueDate<:today order by t.dueDate,t.id
                """, Object[].class).setParameter("today", today).setMaxResults(LIMIT).getResultList().forEach(r ->
            alerts.add(new Alert(key("task", r[0], r[3]), "OVERDUE_TASK", "warning",
                    "Overdue task: " + r[1], "This task is still open.", (LocalDate) r[2], false)));
        db.createQuery("""
                select i.id,i.number,i.dueDate,i.total-s.paid-s.credited,s.version from Invoice i
                join Sale s on s.id=i.saleId where i.dueDate<:today and i.total>s.paid+s.credited order by i.dueDate,i.id
                """, Object[].class).setParameter("today", today).setMaxResults(LIMIT).getResultList().forEach(r ->
            alerts.add(new Alert(key("invoice", r[0], r[4]), "OVERDUE_INVOICE", "warning",
                    "Overdue invoice " + r[1], "₹" + ((BigDecimal) r[3]).toPlainString() + " outstanding",
                    (LocalDate) r[2], false)));
        return List.copyOf(alerts);
    }

    private static String key(String source, Object id, Object... revisions) {
        StringBuilder out = new StringBuilder(source).append('-').append(id);
        for (Object item : revisions) out.append('-').append(item == null ? "0" : item);
        return out.toString();
    }
}
