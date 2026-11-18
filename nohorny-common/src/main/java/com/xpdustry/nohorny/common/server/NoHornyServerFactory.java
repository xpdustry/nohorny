// SPDX-License-Identifier: MIT
package com.xpdustry.nohorny.common.server;

import java.nio.file.Path;
import java.util.ServiceLoader;

/// Creates the servers, the implementation is found with a [ServiceLoader].
public interface NoHornyServerFactory {

    /// Finds the factory in the given class loader, rather than the context one, which the apps embedding the server
    /// do not control.
    ///
    /// @throws IllegalStateException if the class loader has no implementation
    static NoHornyServerFactory load(final ClassLoader loader) {
        return ServiceLoader.load(NoHornyServerFactory.class, loader)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No NoHornyServerFactory found in " + loader));
    }

    /// Creates a server that is not started yet. The directory holds all its files and is created on start.
    NoHornyServer create(NoHornyServerConfig config, Path directory);
}
