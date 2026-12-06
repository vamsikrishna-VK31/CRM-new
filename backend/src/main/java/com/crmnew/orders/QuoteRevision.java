package com.crmnew.orders;

import jakarta.persistence.*;
import java.time.Instant;

/** Snapshot created transactionally; no update/delete API exists for this evidence. */
@Entity
@Table(name="crm_quote_revision", uniqueConstraints=@UniqueConstraint(name="uq_crm_quote_revision",columnNames={"order_id","revision_number"}))
public class QuoteRevision {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Column(name="order_id",nullable=false,updatable=false) Long orderId;
    @Column(name="revision_number",nullable=false,updatable=false) int revisionNumber;
    @Column(name="order_version",nullable=false,updatable=false) long orderVersion;
    @Column(name="recorded_at",nullable=false,updatable=false) Instant recordedAt;
    @Column(name="recorded_by",nullable=false,updatable=false,length=120) String recordedBy;
    @Column(name="snapshot_json",nullable=false,updatable=false,length=100000) String snapshotJson;
    protected QuoteRevision(){}
}
