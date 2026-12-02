package com.hrp.hr.leave.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface LeaveBalanceTransactionRepository extends JpaRepository<LeaveBalanceTransaction, UUID> {

    boolean existsByIdempotencyKey(String key);

    List<LeaveBalanceTransaction> findByBalanceIdOrderByCreatedAtAsc(UUID balanceId);

    List<LeaveBalanceTransaction> findByLeaveRequestIdOrderByCreatedAtAsc(UUID leaveRequestId);

    @Query("select coalesce(sum(t.amount), 0) from LeaveBalanceTransaction t where t.balanceId = :balanceId and t.type in :types")
    BigDecimal sumByTypes(UUID balanceId, Collection<TxType> types);

    @Query("""
            select coalesce(sum(t.amount), 0) from LeaveBalanceTransaction t where t.balanceId = :balanceId
              and t.type in :types and t.effectiveDate < :before""")
    BigDecimal sumByTypesBefore(UUID balanceId, Collection<TxType> types, java.time.LocalDate before);

    @Query("select t from LeaveBalanceTransaction t where t.organizationId = :orgId and t.type = :type and t.createdAt >= :since order by t.createdAt desc")
    List<LeaveBalanceTransaction> recentOfType(UUID orgId, TxType type, Instant since);
}
