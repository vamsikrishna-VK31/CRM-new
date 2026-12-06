package com.crmnew.reconciliation;

import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;

interface BankCreditEventRepository extends JpaRepository<BankCreditEvent,Long> {
    Optional<BankCreditEvent> findByCreditIdAndCreditVersion(long creditId,long version);
    Slice<BankCreditEvent> findByCreditId(long creditId,Pageable pageable);
}
