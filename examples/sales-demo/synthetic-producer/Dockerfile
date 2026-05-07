# Copyright (c) 2026 The Onde Authors.
# Licensed under the Business Source License 1.1.
#
# Producer container for the sales demo. Reuses the cp-kafka image so we
# get kafka-console-producer + kafka-topics with no extra install.
FROM confluentinc/cp-kafka:7.5.0

COPY --chmod=755 produce.sh /produce.sh

ENTRYPOINT ["/produce.sh"]
