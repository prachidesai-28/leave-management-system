package com.hrp.hr.leave.domain;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Cached projection of the ledger for one employee / leave type / year. Updated only by
 * BalanceLedgerService in the same transaction as the ledger entry, under a row lock.
 */
@Entity
@Table(name = "leave_balance")
public class LeaveBalance {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "employee_id", nullable = false)
    private UUID employeeId;

    @Column(name = "leave_type_id", nullable = false)
    private UUID leaveTypeId;

    @Column(name = "balance_year", nullable = false)
    private int year;

    @Column(nullable = false)
    private BigDecimal entitled = BigDecimal.ZERO;

    @Column(nullable = false)
    private BigDecimal consumed = BigDecimal.ZERO;

    @Column(nullable = false)
    private BigDecimal reserved = BigDecimal.ZERO;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    @Version
    private long version;

    protected LeaveBalance() {}

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public UUID getEmployeeId() { return employeeId; }
    public UUID getLeaveTypeId() { return leaveTypeId; }
    public int getYear() { return year; }
    public BigDecimal getEntitled() { return entitled; }
    public BigDecimal getConsumed() { return consumed; }
    public BigDecimal getReserved() { return reserved; }

    public BigDecimal available() {
        return entitled.subtract(consumed).subtract(reserved);
    }

    public void apply(TxType type, BigDecimal amount) {
        switch (type.bucket()) {
            case ENTITLED -> entitled = entitled.add(amount);
            case RESERVED -> reserved = reserved.add(amount);
            case CONSUMED -> consumed = consumed.add(amount);
        }
        updatedAt = Instant.now();
    }
}
