package com.crmnew.purchasing;

import org.springframework.data.jpa.repository.JpaRepository;

interface VendorRepository extends JpaRepository<Vendor, Long> {
    boolean existsByCode(String code);
}
