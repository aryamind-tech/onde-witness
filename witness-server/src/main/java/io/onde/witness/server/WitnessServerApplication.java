/*
 * Copyright (c) 2026 The Onde Authors.
 * Licensed under the Business Source License 1.1.
 */
package io.onde.witness.server;

import io.onde.witness.core.EventSourceFactory;
import io.onde.witness.core.ProofWriterFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;
import java.util.stream.Collectors;

/**
 * Witness server entry point.
 *
 * <p>Discovers exactly one {@link EventSourceFactory} in the classpath via {@link ServiceLoader}
 * (each Docker image is built for a single adapter flavor) and ALL {@link ProofWriterFactory}
 * implementations (the configured {@code output.type} field selects which one runs). The
 * placeholder {@link #main(String[])} below performs the discovery and prints the inventory so the
 * Docker image is non-trivially exercised in CI; the real pipeline loop lands in week-6 sub-prompt
 * 06.03.
 */
public final class WitnessServerApplication {

    private WitnessServerApplication() {}

    public static void main(String[] args) {
        List<EventSourceFactory> sources = new ArrayList<>();
        ServiceLoader.load(EventSourceFactory.class).forEach(sources::add);
        if (sources.size() != 1) {
            System.err.println(
                    "FATAL: expected exactly one EventSourceFactory in the classpath, found "
                            + sources.size()
                            + (sources.isEmpty()
                                    ? " — this image is missing its input adapter (Maven profile?)"
                                    : ": "
                                            + sources.stream()
                                                    .map(EventSourceFactory::flavorId)
                                                    .collect(Collectors.joining(", "))));
            System.exit(2);
        }

        List<ProofWriterFactory> sinks = new ArrayList<>();
        ServiceLoader.load(ProofWriterFactory.class).forEach(sinks::add);
        if (sinks.isEmpty()) {
            System.err.println(
                    "FATAL: no ProofWriterFactory in the classpath — this image cannot produce "
                            + ".owp output (witness-core should provide filesystem at minimum).");
            System.exit(2);
        }

        EventSourceFactory active = sources.get(0);
        System.out.println("onde-witness scaffold: input adapter = " + active.flavorId());
        System.out.println(
                "onde-witness scaffold: output sinks available = "
                        + sinks.stream()
                                .map(ProofWriterFactory::typeId)
                                .collect(Collectors.joining(", ")));
        System.out.println(
                "onde-witness scaffold: real pipeline lands in week-6 sub-prompt 06.03 — "
                        + "exiting cleanly.");
    }
}
