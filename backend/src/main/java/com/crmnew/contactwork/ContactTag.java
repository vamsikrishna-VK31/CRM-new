package com.crmnew.contactwork;

import com.crmnew.contacts.Contact;
import jakarta.persistence.*;

@Entity
@Table(name="crm_contact_tag",uniqueConstraints=@UniqueConstraint(name="uq_contact_tag_pair",columnNames={"contact_id","tag"}))
class ContactTag {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @ManyToOne(fetch=FetchType.LAZY,optional=false)
    @JoinColumn(name="contact_id",nullable=false,updatable=false)
    @org.hibernate.annotations.OnDelete(action=org.hibernate.annotations.OnDeleteAction.CASCADE)
    Contact contact;
    @Column(name="contact_id",insertable=false,updatable=false) Long contactId;
    @Column(nullable=false,length=40,updatable=false) String tag;
}
