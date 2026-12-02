package com.hrp.platform.events;

import java.util.Set;

/**
 * In-process subscriber. Implementations MUST be idempotent: the dispatcher guarantees at-least-once
 * delivery, and runs {@link #handle} in the same transaction that marks the delivery complete.
 */
public interface EventConsumer {

    /** Stable id, e.g. "examples.attendance:leave-absence-projector". */
    String consumerId();

    /** Module that owns this consumer; deliveries are held while that module is inactive. */
    String moduleId();

    Set<String> eventTypes();

    void handle(EventEnvelope event);
}
