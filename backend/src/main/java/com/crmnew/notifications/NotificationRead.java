package com.crmnew.notifications;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "crm_notification_read", uniqueConstraints = @UniqueConstraint(
        name = "uq_notification_read_owner_key", columnNames = {"username", "alert_key"}))
class NotificationRead {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long id;
    @Column(nullable = false, length = 80) String username;
    @Column(name = "alert_key", nullable = false, length = 110) String alertKey;
    @Column(name = "read_at", nullable = false) Instant readAt;
}
