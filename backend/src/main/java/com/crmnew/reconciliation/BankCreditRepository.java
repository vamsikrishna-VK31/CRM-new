package com.crmnew.reconciliation;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.*;

interface BankCreditRepository extends JpaRepository<BankCredit, Long> {
    Slice<BankCredit> findAllBy(Pageable page);
    boolean existsByBankReferenceIn(Collection<String> refs);
    boolean existsByPaymentId(long paymentId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from BankCredit c where c.id = :id")
    Optional<BankCredit> lock(@org.springframework.data.repository.query.Param("id") long id);
}
