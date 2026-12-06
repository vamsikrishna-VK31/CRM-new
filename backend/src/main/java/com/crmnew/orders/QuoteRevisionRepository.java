package com.crmnew.orders;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.*;

public interface QuoteRevisionRepository extends JpaRepository<QuoteRevision,Long> {
    boolean existsByOrderIdAndRevisionNumber(long orderId,int revisionNumber);
    boolean existsByOrderIdAndRecordedByIgnoreCase(long orderId,String recordedBy);
    Page<QuoteRevision> findByOrderId(long orderId,Pageable request);
}
