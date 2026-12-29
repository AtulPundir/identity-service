package com.myapp.identityservice.repository;

import com.myapp.identityservice.domain.ResolveUsage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;

@Repository
public interface ResolveUsageRepository extends JpaRepository<ResolveUsage, String> {

    /**
     * Atomically increment (or create) the caller's counter for the given day.
     * The ON CONFLICT upsert keeps concurrent requests race-free.
     */
    @Modifying
    @Query(value = "INSERT INTO resolve_usage (id, user_id, usage_date, count, created_at, updated_at) " +
            "VALUES (:id, :userId, :usageDate, 1, NOW(), NOW()) " +
            "ON CONFLICT (user_id, usage_date) " +
            "DO UPDATE SET count = resolve_usage.count + 1, updated_at = NOW()",
            nativeQuery = true)
    int upsertIncrement(@Param("id") String id,
                        @Param("userId") String userId,
                        @Param("usageDate") LocalDate usageDate);

    @Query(value = "SELECT r.count FROM resolve_usage r WHERE r.user_id = :userId AND r.usage_date = :usageDate",
            nativeQuery = true)
    Integer findCount(@Param("userId") String userId, @Param("usageDate") LocalDate usageDate);
}
