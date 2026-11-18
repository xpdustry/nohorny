// SPDX-License-Identifier: MIT
package com.xpdustry.nohorny.server;

import com.xpdustry.nohorny.common.server.NoHornyServer;
import com.xpdustry.nohorny.common.server.NoHornyServerConfig;
import com.xpdustry.nohorny.common.server.NoHornyServerFactory;
import java.nio.file.Path;

/// Found by the [java.util.ServiceLoader], so it needs a public no-argument constructor.
public final class NoHornyServerFactoryImpl implements NoHornyServerFactory {

    @Override
    public NoHornyServer create(final NoHornyServerConfig config, final Path directory) {
        return new NoHornyServerImpl(config, directory);
    }
}
