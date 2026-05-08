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
package io.onde.witness.cli;

import java.util.concurrent.Callable;
import picocli.CommandLine;
import picocli.CommandLine.Command;

/**
 * CLI for running Witness manually. Useful for the sales demo where customers want to point Witness
 * at their Kafka topic and see {@code .owp} files appear in a mounted volume without deploying the
 * full server.
 *
 * <p>Like {@code witness-server}, this CLI is built per adapter flavor — the active Maven profile
 * determines which input adapter is on the classpath. Real argument set lands in week-6 sub-prompt
 * 06.03 alongside the server's pipeline loop.
 */
@Command(
        name = "onde-witness",
        description = "Run the Onde Witness pipeline against a configured input source.",
        mixinStandardHelpOptions = true,
        version = "onde-witness 0.1.0-SNAPSHOT")
public final class WitnessCli implements Callable<Integer> {

    @Override
    public Integer call() {
        System.out.println(
                "onde-witness scaffold: implementation lands in week-6 sub-prompt 06.03.");
        return 0;
    }

    public static void main(String[] args) {
        int exit = new CommandLine(new WitnessCli()).execute(args);
        System.exit(exit);
    }
}
