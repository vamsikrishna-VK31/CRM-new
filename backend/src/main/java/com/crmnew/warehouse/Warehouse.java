package com.crmnew.warehouse;

import jakarta.persistence.*;

@Entity
@Table(name = "crm_warehouse")
class Warehouse {
    @Id @Column(length = 80)
    String code;
    @Version
    Long version;
    @Column(nullable = false, length = 180)
    String name;
    @Column(nullable = false, length = 255)
    String location;
    @Column(length = 180)
    String contactName;
    @Column(length = 255)
    String contactEmail;
    @Column(nullable = false)
    boolean active;
}
