/*
 * Copyright (c) 2026 The Onde Authors.
 * Licensed under the Business Source License 1.1.
 */
package io.onde.witness.core;

/**
 * Placeholder for the raw event type that {@link EventSource} implementations emit and {@link
 * ProofPipeline} consumes. Real shape lands in week-6 sub-prompt 06.01.
 *
 * <p>Likely fields when implemented: source-specific ordering token (Kafka offset, CDC LSN, S3
 * object key + line number), timestamp, payload bytes, optional schema hint.
 */
public final class RawEvent {

    private RawEvent() {}
}
