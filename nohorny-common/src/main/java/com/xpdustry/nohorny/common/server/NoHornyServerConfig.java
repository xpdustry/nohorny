// SPDX-License-Identifier: MIT
package com.xpdustry.nohorny.common.server;

/// The settings of a server, built by the app that runs it, the server never reads files or the environment itself.
public record NoHornyServerConfig(Http http) {

    public static final NoHornyServerConfig DEFAULT = new NoHornyServerConfig(Http.DEFAULT);

    /// @param host the address to listen on, a loopback one by default so nothing is exposed by accident
    /// @param port the port to listen on, `0` picks a free one
    public record Http(String host, int port) {

        public static final Http DEFAULT = new Http("127.0.0.1", 8080);

        public Http {
            if (host.isBlank()) {
                throw new IllegalArgumentException("The host is blank");
            }
            if (port < 0 || port > 65535) {
                throw new IllegalArgumentException("The port is out of range: " + port);
            }
        }
    }
}
