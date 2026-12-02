package com.hrp.hr.leave.domain;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Append-only ledger entry. The unique idempotency key prevents double posting (e.g. duplicate deductions). */
@Entity
@Table(name = "leave_balance_transaction")
public class LeaveBalanceTransaction {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "balance_id", nullable = false)
    private UUID balanceId;

    @Enumerated(EnumType.STRING)
    @Column(name = "tx_type", nullable = false)
    private TxType type;

    @Column(nullable = false)
    private BigDecimal amount;

    @Column(name = "effective_date", nullable = false)
    private LocalDate effectiveDate;

    @Column(name = "leave_request_id")
    private UUID leaveRequestId;

    private String reason;

    @Column(name = "idempotency_key", nullable = false, unique = true)
    private String idempotencyKey;

    @Column(name = "created_by")
    private UUID createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected LeaveBalanceTransaction() {}

    public LeaveBalanceTransaction(UUID organizationId, UUID balanceId, TxType type, BigDecimal amount, LocalDate effectiveDate,
                                   UUID leaveRequestId, String reason, String idempotencyKey, UUID createdBy, Instant createdAt) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.balanceId = balanceId;
        this.type = type;
        this.amount = amount;
        this.effectiveDate = effectiveDate;
        this.leaveRequestId = leaveRequestId;
        this.reason = reason;
        this.idempotencyKey = idempotencyKey;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getBalanceId() { return balanceId; }
    public TxType getType() { return type; }
    public BigDecimal getAmount() { return amount; }
    public LocalDate getEffectiveDate() { return effectiveDate; }
    public UUID getLeaveRequestId() { return leaveRequestId; }
    public String getReason() { return reason; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public UUID getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
}
