// SPDX-License-Identifier: MIT
package com.xpdustry.nohorny.common.server;

import java.net.InetSocketAddress;

/// A classification server. It owns every resource it creates, so a closed server leaves no thread, socket or
/// file open behind it, and the class loader that loaded it can be collected.
public interface NoHornyServer extends AutoCloseable {

    /// Opens the database and binds the HTTP server. A failed start releases what it opened before rethrowing.
    ///
    /// @throws IllegalStateException if the server was already started or closed
    void start();

    /// The address the HTTP server is bound to, which tells the actual port when the configured one is `0`.
    ///
    /// @throws IllegalStateException if the server is not running
    InetSocketAddress address();

    /// Stops the HTTP server, waits for the requests in flight, then closes the database. Does nothing if already
    /// closed. A closed server cannot start again, create a new one instead.
    @Override
    void close();
}
