package com.crmnew.shop;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name="crm_shop_order")
public class ShopOrder {
    @Id public UUID id;
    @Column(nullable=false) public Instant placedAt;
    @Column(nullable=false, length=100) public String customerName;
    @Column(nullable=false, length=20) public String phone;
    @Column(nullable=false, columnDefinition="text") public String snapshot;
    @Column(nullable=false) public boolean reviewed;
}
