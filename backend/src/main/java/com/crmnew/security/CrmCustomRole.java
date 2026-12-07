package com.crmnew.security;

import jakarta.persistence.*;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

@Entity
@Table(name = "crm_custom_role")
class CrmCustomRole {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long id;
    @Version long version;
    @Column(nullable = false, length = 64) String name;
    @Column(nullable = false, unique = true, length = 64) String nameKey;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 32) AccountRole baseRole;
    @Column(nullable = false) boolean enabled;
    @ElementCollection
    @CollectionTable(name = "crm_custom_role_permission", joinColumns = @JoinColumn(name = "role_id"))
    @MapKeyEnumerated(EnumType.STRING) @MapKeyColumn(name = "area", length = 32)
    @Enumerated(EnumType.STRING) @Column(name = "level", nullable = false, length = 8)
    Map<CustomPermissions.Area, CustomPermissions.Level> permissions = new EnumMap<>(CustomPermissions.Area.class);
}

interface CustomRoleRepository extends JpaRepository<CrmCustomRole, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from CrmCustomRole r where r.id = :id")
    Optional<CrmCustomRole> lock(long id);

    @Query("select r from CrmCustomRole r left join fetch r.permissions where r.id = :id")
    Optional<CrmCustomRole> effective(long id);
}
