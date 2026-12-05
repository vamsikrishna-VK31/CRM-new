package com.crmnew.contacts;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;
public interface ContactRepository extends JpaRepository<Contact,Long> {
 Page<Contact> findByKind(Contact.Kind kind, Pageable page);
 Optional<Contact> findByIdAndKind(Long id,Contact.Kind kind);
 long countByKind(Contact.Kind kind);
}
