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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.onde.witness.core.EventSource;
import io.onde.witness.core.EventSourceFactory;
import io.onde.witness.core.OutputConfig;
import io.onde.witness.core.ProofWriter;
import io.onde.witness.core.ProofWriterFactory;
import io.onde.witness.core.RawEvent;
import io.onde.witness.core.SourceConfig;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class SpiResolverTest {

    @Test
    void resolveInputFactoryRejectsEmptyClasspath() {
        assertThatThrownBy(() -> SpiResolver.pickInputFactory(List.of()))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("No EventSourceFactory");
    }

    @Test
    void resolveInputFactoryReturnsTheSoleFactory() {
        var only = new StubInputFactory("kafka");
        EventSourceFactory picked = SpiResolver.pickInputFactory(List.of(only));
        assertThat(picked).isSameAs(only);
    }

    @Test
    void resolveInputFactoryRejectsMultipleFactories() {
        var a = new StubInputFactory("kafka");
        var b = new StubInputFactory("postgres-cdc");
        assertThatThrownBy(() -> SpiResolver.pickInputFactory(List.of(a, b)))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("Multiple EventSourceFactory")
                .hasMessageContaining("kafka")
                .hasMessageContaining("postgres-cdc");
    }

    @Test
    void resolveOutputFactoryMatchesByTypeId() {
        var fs = new StubOutputFactory("filesystem");
        var s3 = new StubOutputFactory("s3");
        ProofWriterFactory picked = SpiResolver.pickOutputFactory(List.of(fs, s3), "s3");
        assertThat(picked).isSameAs(s3);
    }

    @Test
    void resolveOutputFactoryRejectsUnknownType() {
        var fs = new StubOutputFactory("filesystem");
        var s3 = new StubOutputFactory("s3");
        assertThatThrownBy(() -> SpiResolver.pickOutputFactory(List.of(fs, s3), "azure-blob"))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("azure-blob")
                .hasMessageContaining("filesystem")
                .hasMessageContaining("s3");
    }

    @Test
    void serviceLoaderFindsBundledOutputFactories() {
        // Sanity check that the test classpath actually exposes the bundled
        // ProofWriterFactory implementations (filesystem from witness-core,
        // s3 from witness-sink-s3) — this is what the live resolver relies on.
        ProofWriterFactory fs = new SpiResolver().resolveOutputFactory("filesystem");
        assertThat(fs.typeId()).isEqualTo("filesystem");
        ProofWriterFactory s3 = new SpiResolver().resolveOutputFactory("s3");
        assertThat(s3.typeId()).isEqualTo("s3");
    }

    @Test
    void serviceLoaderFindsExactlyOneBundledInputFactory() {
        // The active build profile is `kafka`, so the witness-server reactor
        // bundles exactly one EventSourceFactory.
        EventSourceFactory found = new SpiResolver().resolveInputFactory();
        assertThat(found.typeId()).isEqualTo("kafka");
    }

    // ---- stubs ----

    private static final class StubInputFactory implements EventSourceFactory {
        private final String typeId;

        StubInputFactory(String typeId) {
            this.typeId = typeId;
        }

        @Override
        public String typeId() {
            return typeId;
        }

        @Override
        public SourceConfig parseConfig(Map<String, Object> raw) {
            return () -> typeId;
        }

        @Override
        public EventSource create(SourceConfig config) {
            return new EventSource() {
                @Override
                public void start(Consumer<RawEvent> callback) {}

                @Override
                public void close() {}
            };
        }
    }

    private static final class StubOutputFactory implements ProofWriterFactory {
        private final String typeId;

        StubOutputFactory(String typeId) {
            this.typeId = typeId;
        }

        @Override
        public String typeId() {
            return typeId;
        }

        @Override
        public OutputConfig parseConfig(Map<String, Object> raw) {
            return () -> typeId;
        }

        @Override
        public ProofWriter create(OutputConfig config) {
            return new ProofWriter() {
                @Override
                public void write(String key, byte[] data) throws java.io.IOException {}

                @Override
                public void close() throws java.io.IOException {}
            };
        }
    }
}
