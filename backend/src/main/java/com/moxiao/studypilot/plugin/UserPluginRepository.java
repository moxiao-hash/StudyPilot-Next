package com.moxiao.studypilot.plugin;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

interface UserPluginRepository extends JpaRepository<UserPlugin, String> {
    List<UserPlugin> findByOwnerIdOrderByCreatedAtDescIdDesc(String ownerId);
    Optional<UserPlugin> findByOwnerIdAndId(String ownerId, String id);
    @Query("select p.id from UserPlugin p where p.ownerId = :ownerId and p.slug = :slug")
    Optional<String> findOwnedIdBySlug(String ownerId, String slug);

    List<UserPlugin> findByOwnerIdAndStatusAndPluginTypeOrderBySlug(
            String ownerId, PluginDtos.Status status, PluginDtos.Type type);

    boolean existsByOwnerIdAndSlug(String ownerId, String slug);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from UserPlugin p where p.ownerId = :ownerId and p.id = :id")
    Optional<UserPlugin> lockOwned(String ownerId, String id);
}
