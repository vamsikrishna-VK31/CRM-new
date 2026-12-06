package com.crmnew.purchase;
import jakarta.persistence.*;
@Entity @Table(name="crm_vendor")
public class Vendor {
 @Id @GeneratedValue(strategy=GenerationType.IDENTITY) public Long id;
 @Column(nullable=false,unique=true,length=80) public String code;
 @Column(nullable=false,length=180) public String name;
 public String email,phone,gstNumber,address;
}
