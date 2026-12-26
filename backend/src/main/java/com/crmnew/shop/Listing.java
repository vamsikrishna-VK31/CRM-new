package com.crmnew.shop;

import jakarta.persistence.*;

@Entity
@Table(name="crm_shop_listing")
public class Listing {
    @Id public Long productId;
}
