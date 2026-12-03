package com.hrp.hr.leave.domain;

/** Ledger transaction types. Each type affects exactly one bucket of the balance projection. */
public enum TxType {
    OPENING(Bucket.ENTITLED), ALLOCATION(Bucket.ENTITLED), ACCRUAL(Bucket.ENTITLED), CARRY_FORWARD(Bucket.ENTITLED),
    EXPIRY(Bucket.ENTITLED), ADJUSTMENT(Bucket.ENTITLED), ENCASHMENT(Bucket.ENTITLED),
    RESERVATION(Bucket.RESERVED), RESERVATION_RELEASE(Bucket.RESERVED),
    CONSUMPTION(Bucket.CONSUMED), CONSUMPTION_REVERSAL(Bucket.CONSUMED);

    public enum Bucket { ENTITLED, RESERVED, CONSUMED }

    private final Bucket bucket;

    TxType(Bucket bucket) {
        this.bucket = bucket;
    }

    public Bucket bucket() {
        return bucket;
    }
}
