package com.crmnew.warehouse;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

interface WarehouseRepository extends JpaRepository<Warehouse, String> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_READ)
    @org.springframework.data.jpa.repository.Query("select w from Warehouse w where w.code=:code")
    java.util.Optional<Warehouse> lockForRead(@org.springframework.data.repository.query.Param("code") String code);
    Page<Warehouse> findByActive(boolean active, Pageable pageable);
}
