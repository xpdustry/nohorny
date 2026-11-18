// SPDX-License-Identifier: MIT
package com.xpdustry.nohorny.server.standalone;

import com.xpdustry.nohorny.common.server.NoHornyServerFactory;
import java.nio.file.Path;

public final class NoHornyStandalone {

    private NoHornyStandalone() {}

    /// Takes the path of the config file as its only optional argument, `config.yaml` by default.
    public static void main(final String[] args) {
        final var config = StandaloneConfig.load(Path.of(args.length > 0 ? args[0] : "config.yaml"), System.getenv());
        // Found like the plugin finds it, so the standalone exercises the same entry point
        final var server = NoHornyServerFactory.load(NoHornyStandalone.class.getClassLoader())
                .create(config.server(), config.directory());
        // Registered first, so a SIGTERM during the start still waits for it then closes the server
        Runtime.getRuntime().addShutdownHook(new Thread(server::close, "nohorny-shutdown"));
        // The non-daemon HTTP dispatcher keeps the JVM running once main returns
        server.start();
    }
}
