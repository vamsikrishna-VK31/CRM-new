package com.crmnew.contactwork;

import com.crmnew.contacts.Contact;
import jakarta.persistence.*;

@Entity
@Table(name="crm_contact_saved_view",uniqueConstraints=@UniqueConstraint(name="uq_contact_saved_view_owner_kind_name",columnNames={"owner_name","kind","name_key"}))
class SavedContactView {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Column(name="owner_name",nullable=false,length=80,updatable=false) String owner;
    @Enumerated(EnumType.STRING) @Column(nullable=false,length=32,updatable=false) Contact.Kind kind;
    @Column(nullable=false,length=80) String name;
    @Column(name="name_key",nullable=false,length=80,updatable=false) String nameKey;
    @Column(length=80) String searchText;
    @Column(length=40) String tag;
    @Enumerated(EnumType.STRING) @Column(length=24) Contact.Stage stage;
    @Column(length=80) String segment;
}
