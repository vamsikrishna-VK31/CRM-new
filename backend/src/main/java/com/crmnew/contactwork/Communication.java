package com.crmnew.contactwork;

import com.crmnew.contacts.Contact;
import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name="crm_contact_communication")
class Communication {
    enum Channel { NOTE, CALL, EMAIL, MEETING }
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @ManyToOne(fetch=FetchType.LAZY,optional=false)
    @JoinColumn(name="contact_id",nullable=false,updatable=false)
    @org.hibernate.annotations.OnDelete(action=org.hibernate.annotations.OnDeleteAction.CASCADE)
    Contact contact;
    @Column(name="contact_id",insertable=false,updatable=false) Long contactId;
    @Enumerated(EnumType.STRING) @Column(nullable=false,length=16,updatable=false) Channel channel;
    @Column(nullable=false,length=2000,updatable=false) String body;
    @Column(nullable=false,updatable=false) Instant recordedAt;
    @Column(nullable=false,length=80,updatable=false) String recordedBy;
}
