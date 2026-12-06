package com.crmnew.contacts;
import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.Instant;
@Entity
@Table(name="crm_contact")
public class Contact {
 @Id @GeneratedValue(strategy=GenerationType.IDENTITY) public Long id;
 @Version public Long version;
 @Enumerated(EnumType.STRING) @Column(nullable=false) public Kind kind;
 @Column(nullable=false,length=180) public String name;
 public String company,email,phone,source,priority,assignee,gstNumber,address,segment;
 public Integer rating;
 @Enumerated(EnumType.STRING) public Stage stage;
 @Column(length=4000) public String notes;
 public LocalDate followUp;
 @Column(updatable=false) public Instant createdAt;
 @com.fasterxml.jackson.annotation.JsonIgnore @Column(length=120,updatable=false) public String createdBy;
 @PrePersist void recordCreationTime(){if(createdAt==null)createdAt=Instant.now();}
 public enum Kind {LEAD,CUSTOMER}
 public enum Stage {NEW,CONTACTED,QUALIFIED,PROPOSAL_SENT,NEGOTIATION,WON,LOST}
}
