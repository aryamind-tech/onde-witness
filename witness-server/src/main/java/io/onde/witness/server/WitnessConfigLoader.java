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

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/**
 * Loads {@link WitnessServerConfig} from a YAML file or stream. Strict by default: unknown fields
 * raise a {@link ConfigException} so misspelled keys do not silently fall through.
 */
public final class WitnessConfigLoader {

    private final ObjectMapper mapper;

    public WitnessConfigLoader() {
        this.mapper =
                new ObjectMapper(new YAMLFactory())
                        .registerModule(new JavaTimeModule())
                        .setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true)
                        .configure(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES, true);
    }

    public WitnessServerConfig load(Path configFile) {
        Objects.requireNonNull(configFile, "configFile");
        try (InputStream in = Files.newInputStream(configFile)) {
            return loadFromStream(in, configFile.toString());
        } catch (IOException e) {
            throw new ConfigException("Failed to read Witness config from " + configFile, e);
        }
    }

    public WitnessServerConfig loadFromStream(InputStream stream, String origin) {
        Objects.requireNonNull(stream, "stream");
        try {
            return mapper.readValue(stream, WitnessServerConfig.class);
        } catch (IOException e) {
            throw new ConfigException(
                    "Failed to parse Witness config (" + origin + "): " + e.getMessage(), e);
        }
    }
}
