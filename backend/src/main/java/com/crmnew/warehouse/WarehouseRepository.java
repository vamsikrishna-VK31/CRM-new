package com.crmnew.warehouse;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

interface WarehouseRepository extends JpaRepository<Warehouse, String> {
    Page<Warehouse> findByActive(boolean active, Pageable pageable);
}
