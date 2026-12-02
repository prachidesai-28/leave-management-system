package com.hrp.platform.security;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AppUserRepository extends JpaRepository<AppUser, UUID> {

    @Query("select u from AppUser u where lower(u.email) = lower(:email)")
    Optional<AppUser> findByEmail(String email);

    Optional<AppUser> findByIdAndOrganizationId(UUID id, UUID organizationId);

    List<AppUser> findByOrganizationIdOrderByDisplayName(UUID organizationId);

    @Query("select u from AppUser u join u.roles r where u.organizationId = :orgId and r = :role and u.status = 'ACTIVE'")
    List<AppUser> findActiveByRole(UUID orgId, String role);
}
