package com.crmnew.notifications;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

interface NotificationReadRepository extends JpaRepository<NotificationRead, Long> {
    List<NotificationRead> findByUsernameAndAlertKeyIn(String username, Collection<String> keys);
    boolean existsByUsernameAndAlertKey(String username, String alertKey);
}
