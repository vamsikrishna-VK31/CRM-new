package com.crmnew.purchasing;

import jakarta.persistence.*;

@Entity
@Table(name = "crm_vendor")
class Vendor {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
    @Version
    Long version;
    @Column(nullable = false, unique = true, length = 60)
    String code;
    @Column(nullable = false, length = 180)
    String name;
    @Column(length = 255)
    String email;
    @Column(length = 50)
    String phone;
}
