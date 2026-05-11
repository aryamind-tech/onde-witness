/*
 * Copyright (c) 2026 Aryamind SARL. All rights reserved.
 *
 * This file is part of Onde commercial software.
 * Use is governed by the proprietary license at the repository root
 * (see LICENSE file). Commercial license terms apply.
 *
 * Unauthorized copying, distribution, modification, or use of this
 * file, via any medium, is strictly prohibited.
 */
package io.onde.witness.server.telemetry;

import io.onde.witness.server.WitnessServerConfig.TelemetrySection;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Opt-in anonymous telemetry reporter (07.02 Phase 5). Default-disabled; no outbound network call
 * unless the operator sets {@code telemetry.enabled: true} in {@code witness.yaml}.
 *
 * <p>The reporter exposes two surfaces:
 *
 * <ul>
 *   <li>{@link #isEnabled()} — fast guard so callers can skip snapshot construction entirely on the
 *       disabled path.
 *   <li>{@link #report(TelemetrySnapshot)} — POSTs the JSON payload to the configured endpoint.
 *       Failures are logged at WARN and swallowed; telemetry never blocks witness operation.
 * </ul>
 *
 * <p>Wire path is exercised by the unit tests, but the default-disabled assertion ensures no
 * outbound HTTP call escapes a CI host.
 */
public final class TelemetryReporter {

    private static final Logger LOG = LoggerFactory.getLogger(TelemetryReporter.class);

    private final boolean enabled;
    private final URI endpoint;
    private final HttpClient httpClient;
    private final Duration requestTimeout;

    /** Production constructor. Wires a JDK {@link HttpClient} with sensible defaults. */
    public TelemetryReporter(TelemetrySection config) {
        this(
                config.effectiveEnabled(),
                URI.create(config.effectiveEndpoint()),
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build(),
                Duration.ofSeconds(10));
    }

    /** Visible for tests. */
    public TelemetryReporter(
            boolean enabled, URI endpoint, HttpClient httpClient, Duration requestTimeout) {
        this.enabled = enabled;
        this.endpoint = Objects.requireNonNull(endpoint, "endpoint");
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient");
        this.requestTimeout = Objects.requireNonNull(requestTimeout, "requestTimeout");
    }

    public boolean isEnabled() {
        return enabled;
    }

    public URI endpoint() {
        return endpoint;
    }

    /**
     * Send the snapshot to the configured endpoint. No-op when telemetry is disabled. Returns
     * {@code true} iff the server replied with a 2xx; never throws.
     */
    public boolean report(TelemetrySnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        if (!enabled) {
            return false;
        }
        String body = snapshot.toJson();
        HttpRequest request =
                HttpRequest.newBuilder()
                        .uri(endpoint)
                        .timeout(requestTimeout)
                        .header("Content-Type", "application/json")
                        .header("User-Agent", "onde-witness-telemetry/0.1.0")
                        .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                        .build();
        try {
            HttpResponse<Void> resp =
                    httpClient.send(request, HttpResponse.BodyHandlers.discarding());
            int status = resp.statusCode();
            if (status >= 200 && status < 300) {
                return true;
            }
            LOG.warn(
                    "Telemetry endpoint returned status {} (no retry; opt-in best-effort)", status);
            return false;
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            LOG.warn("Telemetry POST failed (no retry; opt-in best-effort): {}", e.getMessage());
            return false;
        }
    }
}
