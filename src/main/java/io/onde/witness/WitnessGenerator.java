package io.onde.witness;

/**
 * Placeholder entry point for the .owp witness generator. The real implementation will assemble an
 * OndeWitnessProof from a producer's event chain, sign it with the producer's ECDSA P-256 key, and
 * serialise it under the .owp on-disk layout. Intentionally empty for now; this module is created
 * so the multi-module build is complete and other modules can declare a dependency on it.
 */
public final class WitnessGenerator {
    private WitnessGenerator() {}
}
