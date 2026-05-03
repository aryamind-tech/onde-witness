# Copyright (c) 2026 The Onde Authors.
# Licensed under the Business Source License 1.1.
#
# Parameterised Witness Docker image. One image per input adapter flavor;
# output destination is a runtime configuration choice (filesystem, S3,
# etc.). See SPEC_DECISIONS.md D25 + D31.

FROM eclipse-temurin:21-jre-jammy AS runtime

ARG ADAPTER_FLAVOR=kafka

LABEL org.opencontainers.image.source="https://github.com/aryamind-tech/onde-witness"
LABEL org.opencontainers.image.licenses="BUSL-1.1"
LABEL onde.adapter.flavor="${ADAPTER_FLAVOR}"

WORKDIR /opt/onde-witness

# Copy the per-flavor witness-server JAR + its lib/ directory built by
# `mvn -P ${ADAPTER_FLAVOR} package`. The jar's manifest sets
# Class-Path: lib/<dep>.jar... so this layout is sufficient for
# `java -jar` to resolve every transitive dep. Week-6 sub-prompt 06.03
# swaps this for a shaded uber-jar.
COPY witness-server/target/witness-server-${ADAPTER_FLAVOR}-*.jar ./witness-server.jar
COPY witness-server/target/lib ./lib
COPY docker/entrypoint.sh ./entrypoint.sh
RUN chmod +x entrypoint.sh

EXPOSE 8080 9090

ENTRYPOINT ["./entrypoint.sh"]
