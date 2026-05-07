/*
 * Copyright (c) 2026 The Onde Authors.
 * Licensed under the Business Source License 1.1.
 */
package io.onde.witness.core;

/**
 * Optional capability for {@link EventSource} implementations that track an external upstream
 * offset (Kafka consumer offset, Postgres CDC LSN, etc.). The pipeline notifies the source after
 * each {@code .owp} file is durably written so the source can advance its offset only for events
 * that survived a successful proof emission.
 *
 * <p>Sources without external-offset semantics (file replay, idempotent retry, webhook ingest)
 * simply do NOT implement this interface. The pipeline detects via {@code instanceof} and skips the
 * call.
 */
public interface OffsetCommittable {

    /**
     * Commit the upstream offset for every event whose HLC is less than or equal to {@code
     * upToHlc}. Idempotent — calling with the same {@code upToHlc} twice is a no-op on the second
     * call.
     */
    void commitDurable(long upToHlc);
}
