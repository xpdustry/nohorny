// SPDX-License-Identifier: MIT
package com.xpdustry.nohorny.server;

import com.sun.net.httpserver.HttpServer;
import com.xpdustry.nohorny.common.server.NoHornyServer;
import com.xpdustry.nohorny.common.server.NoHornyServerConfig;
import com.xpdustry.nohorny.server.database.SQLiteDatabaseImpl;
import com.xpdustry.nohorny.server.http.Access;
import com.xpdustry.nohorny.server.http.HttpRouter;
import com.xpdustry.nohorny.server.http.Response;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

final class NoHornyServerImpl implements NoHornyServer {

    private static final Logger log = LoggerFactory.getLogger(NoHornyServerImpl.class);
    // Bounds the wait for the requests in flight, a stuck one must not hang the shutdown of the app
    private static final int STOP_DELAY_SECONDS = 5;

    private final NoHornyServerConfig config;
    private final Path directory;
    private State state = State.NEW;
    private @Nullable SQLiteDatabaseImpl database;
    private @Nullable ExecutorService executor;
    private @Nullable HttpServer http;

    NoHornyServerImpl(final NoHornyServerConfig config, final Path directory) {
        this.config = config;
        this.directory = directory;
    }

    @Override
    public synchronized void start() {
        if (this.state != State.NEW) {
            throw new IllegalStateException("The server was already started");
        }
        this.state = State.RUNNING;
        try {
            Files.createDirectories(this.directory);
            this.database = SQLiteDatabaseImpl.open(this.directory.resolve("database.sqlite"));
            final var router = new HttpRouter(JsonMapper.builder().build());
            router.route("GET", "/api/health", Access.PUBLIC, request -> Response.ok(new Health("ok", Version.VALUE)));
            this.executor = Executors.newThreadPerTaskExecutor(
                    Thread.ofVirtual().name("nohorny-http-", 0).factory());
            final var http = HttpServer.create(
                    new InetSocketAddress(
                            this.config.http().host(), this.config.http().port()),
                    0);
            this.http = http;
            http.setExecutor(this.executor);
            http.createContext("/", router);
            http.start();
            log.info("NoHorny server {} listening on {}", Version.VALUE, http.getAddress());
        } catch (final IOException exception) {
            this.close();
            throw new UncheckedIOException("Failed to start the server", exception);
        } catch (final RuntimeException | Error throwable) {
            this.close();
            throw throwable;
        }
    }

    @Override
    public synchronized InetSocketAddress address() {
        if (this.state != State.RUNNING || this.http == null) {
            throw new IllegalStateException("The server is not running");
        }
        return this.http.getAddress();
    }

    /// Stops in the reverse order of the start, the requests in flight still need the database.
    @Override
    public synchronized void close() {
        if (this.state == State.CLOSED) {
            return;
        }
        this.state = State.CLOSED;
        if (this.http != null) {
            this.http.stop(STOP_DELAY_SECONDS);
            this.http = null;
        }
        if (this.executor != null) {
            this.executor.close();
            this.executor = null;
        }
        if (this.database != null) {
            this.database.close();
            this.database = null;
        }
        log.info("NoHorny server stopped");
    }

    private enum State {
        NEW,
        RUNNING,
        CLOSED
    }

    public record Health(String status, String version) {}
}
