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
package io.onde.witness.server;

import io.onde.witness.core.EventSourceFactory;
import io.onde.witness.core.ProofWriterFactory;
import java.util.List;
import java.util.ServiceLoader;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

/**
 * Discovers {@link EventSourceFactory} and {@link ProofWriterFactory} implementations via Java's
 * {@link ServiceLoader}. Per the Option B distribution model ({@code SPEC_DECISIONS.md} D25 / D31):
 *
 * <ul>
 *   <li>Witness expects EXACTLY ONE {@link EventSourceFactory} in the classpath (each Docker image
 *       bundles exactly one input adapter). Zero or multiple triggers a {@link ConfigException}
 *       with the discovered set listed.
 *   <li>Multiple {@link ProofWriterFactory} implementations CAN coexist (filesystem + s3 + future
 *       ones); the {@code output.type} field in the YAML config selects which one is instantiated.
 * </ul>
 */
public final class SpiResolver {

    public EventSourceFactory resolveInputFactory() {
        return pickInputFactory(loadAll(EventSourceFactory.class));
    }

    public ProofWriterFactory resolveOutputFactory(String typeId) {
        return pickOutputFactory(loadAll(ProofWriterFactory.class), typeId);
    }

    /** Validation logic split out so tests can drive zero/one/many paths without ServiceLoader. */
    static EventSourceFactory pickInputFactory(List<EventSourceFactory> factories) {
        if (factories.isEmpty()) {
            throw new ConfigException(
                    "No EventSourceFactory found in classpath. Each Witness Docker image must"
                            + " bundle exactly one input adapter (Maven profile selects which).");
        }
        if (factories.size() > 1) {
            String types =
                    factories.stream()
                            .map(EventSourceFactory::typeId)
                            .collect(Collectors.joining(", "));
            throw new ConfigException(
                    "Multiple EventSourceFactory implementations found: ["
                            + types
                            + "]. Each Witness Docker image must bundle exactly one input"
                            + " adapter.");
        }
        return factories.get(0);
    }

    static ProofWriterFactory pickOutputFactory(List<ProofWriterFactory> factories, String typeId) {
        return factories.stream()
                .filter(f -> f.typeId().equals(typeId))
                .findFirst()
                .orElseThrow(
                        () ->
                                new ConfigException(
                                        "No ProofWriterFactory matches output.type='"
                                                + typeId
                                                + "'. Available types: "
                                                + factories.stream()
                                                        .map(ProofWriterFactory::typeId)
                                                        .collect(Collectors.joining(", "))));
    }

    private static <T> List<T> loadAll(Class<T> spi) {
        return StreamSupport.stream(ServiceLoader.load(spi).spliterator(), false).toList();
    }
}
