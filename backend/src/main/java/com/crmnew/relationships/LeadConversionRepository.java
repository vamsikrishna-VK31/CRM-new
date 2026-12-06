package com.crmnew.relationships;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

interface LeadConversionRepository extends JpaRepository<LeadConversion, Long> {
    Optional<LeadConversion> findByLeadId(Long leadId);
}
