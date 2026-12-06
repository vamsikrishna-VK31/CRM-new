package com.crmnew.contacts;
import org.springframework.data.domain.*;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.util.Optional;
public interface ContactRepository extends JpaRepository<Contact,Long> {
 Page<Contact> findByKind(Contact.Kind kind, Pageable page);
 Optional<Contact> findByIdAndKind(Long id,Contact.Kind kind);
 @Lock(LockModeType.PESSIMISTIC_WRITE)
 @Query("select c from Contact c where c.id=:id and c.kind=:kind")
 Optional<Contact> lockByIdAndKind(@Param("id") Long id,@Param("kind") Contact.Kind kind);
 @Query("select count(s.id) from Sale s where s.customerId=:id")
 long countLinkedSales(@Param("id") long id);
 @Query("select count(o.id) from SalesOrder o where o.customerId=:id")
 long countLinkedOrders(@Param("id") long id);
 @Query(value="select count(*) from crm_staff_assignment where lead_id=:id",nativeQuery=true)
 long countAssignments(@Param("id") long id);
 long countByKind(Contact.Kind kind);
}
