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

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.onde.witness.core.EventSource;
import io.onde.witness.core.EventSourceFactory;
import io.onde.witness.core.OffsetCommittable;
import io.onde.witness.core.OutputConfig;
import io.onde.witness.core.ProofPipeline;
import io.onde.witness.core.ProofWriter;
import io.onde.witness.core.ProofWriterFactory;
import io.onde.witness.core.SourceConfig;
import io.onde.witness.core.WitnessIdentity;
import io.onde.witness.core.resilience.MicrometerWitnessMetrics;
import io.onde.witness.core.resilience.ResilienceConfig;
import io.onde.witness.core.resilience.ResilientEventSource;
import io.onde.witness.core.resilience.ResilientProofWriter;
import io.onde.witness.core.resilience.WitnessMetrics;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Witness server entry point.
 *
 * <p>Sequence on startup:
 *
 * <ol>
 *   <li>Load YAML config from the path passed as the single argument.
 *   <li>Resolve exactly one {@link EventSourceFactory} via {@link SpiResolver}. Fail fast if zero
 *       or multiple are found.
 *   <li>Resolve the {@link ProofWriterFactory} matching {@code config.output.type}.
 *   <li>Load the {@link WitnessIdentity} from the configured PEM file.
 *   <li>Parse the input + output sub-blocks via the resolved factories.
 *   <li>Construct {@link ProofPipeline} and start the rotation timer (when the config requested
 *       time-based rotation).
 *   <li>Register a JVM shutdown hook that closes the source, flushes the pipeline, and closes the
 *       writer.
 *   <li>Block on {@link EventSource#start} for the lifetime of the process.
 * </ol>
 *
 * <p>Exit codes: {@code 0} on graceful shutdown; {@code 2} on usage / config error.
 */
public final class WitnessServerApplication {

    private static final Logger LOG = LoggerFactory.getLogger(WitnessServerApplication.class);

    private WitnessServerApplication() {}

    public static void main(String[] args) {
        if (args.length != 1) {
            System.err.println("Usage: WitnessServerApplication <config-yaml-path>");
            System.exit(2);
        }
        Path configPath = Paths.get(args[0]);
        try {
            run(configPath);
        } catch (ConfigException e) {
            System.err.println("FATAL: " + e.getMessage());
            System.exit(2);
        } catch (Exception e) {
            LOG.error("Witness server crashed", e);
            System.exit(2);
        }
    }

    /** Visible for tests — the integration smoke drives the wiring path here. */
    static void run(Path configPath) throws IOException {
        WitnessServerConfig config = new WitnessConfigLoader().load(configPath);
        SpiResolver spi = new SpiResolver();

        EventSourceFactory inputFactory = spi.resolveInputFactory();
        if (!inputFactory.typeId().equals(config.inputType())) {
            throw new ConfigException(
                    "config.input.type='"
                            + config.inputType()
                            + "' does not match the bundled input adapter '"
                            + inputFactory.typeId()
                            + "'. Each Witness Docker image is built for one adapter flavor.");
        }
        ProofWriterFactory outputFactory = spi.resolveOutputFactory(config.outputType());

        WitnessIdentity identity = IdentityLoader.load(config.identity());
        SourceConfig sourceConfig = inputFactory.parseConfig(config.input());
        OutputConfig outputConfig = outputFactory.parseConfig(config.output());

        // D54 / 09.05 — wrap the SPI-resolved source and writer in the
        // resilience decorators. Defaults (defined in ResilienceConfig) are
        // production-grade; advanced operators tune via the YAML
        // `resilience:` block.
        ResilienceConfig resilience = config.toResilienceConfig();
        WitnessMetrics metrics = new MicrometerWitnessMetrics(new SimpleMeterRegistry());
        try (EventSource source =
                        new ResilientEventSource(
                                () -> inputFactory.create(sourceConfig),
                                resilience.kafkaPoll(),
                                metrics);
                ProofWriter writer =
                        new ResilientProofWriter(
                                outputFactory.create(outputConfig),
                                resilience.s3Write(),
                                metrics)) {
            ProofPipeline pipeline =
                    new ProofPipeline(
                            identity,
                            writer,
                            config.toRotationPolicy(),
                            config.log(),
                            durableHlc -> commitOffset(source, durableHlc));

            ScheduledExecutorService scheduler = startRotationScheduler(pipeline, config);
            registerShutdownHook(source, pipeline, scheduler);

            LOG.info(
                    "Witness server starting: instance={}, input={}, output={}, log={}",
                    identity.instanceId(),
                    inputFactory.typeId(),
                    outputFactory.typeId(),
                    config.log());

            // Blocks for the lifetime of the source.
            source.start(pipeline::onEvent);
        }
    }

    private static ScheduledExecutorService startRotationScheduler(
            ProofPipeline pipeline, WitnessServerConfig config) {
        ScheduledExecutorService scheduler =
                Executors.newSingleThreadScheduledExecutor(
                        r -> {
                            Thread t = new Thread(r, "witness-rotation-timer");
                            t.setDaemon(true);
                            return t;
                        });
        if (config.rotation().interval() != null) {
            long ms = config.rotation().interval().toMillis();
            scheduler.scheduleAtFixedRate(pipeline::onRotationTimer, ms, ms, TimeUnit.MILLISECONDS);
            LOG.info("rotation scheduler armed: interval={}ms", ms);
        }
        return scheduler;
    }

    private static void registerShutdownHook(
            EventSource source, ProofPipeline pipeline, ScheduledExecutorService scheduler) {
        Runtime.getRuntime()
                .addShutdownHook(
                        new Thread(
                                () -> {
                                    LOG.info("shutdown hook firing");
                                    scheduler.shutdownNow();
                                    try {
                                        source.close();
                                    } catch (RuntimeException e) {
                                        LOG.warn("source.close raised", e);
                                    }
                                    try {
                                        pipeline.close();
                                    } catch (RuntimeException e) {
                                        LOG.warn("pipeline.close raised", e);
                                    }
                                },
                                "witness-shutdown"));
    }

    private static void commitOffset(EventSource source, long durableHlc) {
        if (source instanceof OffsetCommittable c) {
            try {
                c.commitDurable(durableHlc);
            } catch (RuntimeException e) {
                LOG.error("OffsetCommittable.commitDurable raised", e);
                throw e;
            }
        }
        // Sources without offset semantics intentionally skip — file replay,
        // webhook ingest, etc.
    }
}
