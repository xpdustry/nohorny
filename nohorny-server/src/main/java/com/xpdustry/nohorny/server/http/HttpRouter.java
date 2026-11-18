// SPDX-License-Identifier: MIT
package com.xpdustry.nohorny.server.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/// Dispatches the requests to the routes by method and path. A path matches a pattern like `/api/users/{name}`
/// segment by segment, where `{name}` matches any single non-empty segment. The routes are registered before the
/// HTTP server starts and never change after, so they need no synchronization.
public final class HttpRouter implements HttpHandler {

    private static final Logger log = LoggerFactory.getLogger(HttpRouter.class);

    private final JsonMapper mapper;
    private final List<Route> routes = new ArrayList<>();

    public HttpRouter(final JsonMapper mapper) {
        this.mapper = mapper;
    }

    public HttpRouter route(final String method, final String path, final Access access, final RouteHandler handler) {
        final var upper = method.toUpperCase(Locale.ROOT);
        if (!path.startsWith("/")) {
            throw new IllegalArgumentException("The path must start with a slash: " + path);
        }
        final var segments = List.of(path.substring(1).split("/", -1));
        for (final var route : this.routes) {
            if (route.method.equals(upper) && route.segments.equals(segments)) {
                throw new IllegalArgumentException("The route " + method + " " + path + " already exists");
            }
        }
        this.routes.add(new Route(upper, segments, access, handler));
        return this;
    }

    @Override
    public void handle(final HttpExchange exchange) {
        try (exchange) {
            // The server only serves the API and the pages of private data, none of which belongs in a search engine
            exchange.getResponseHeaders().set("X-Robots-Tag", "noindex, nofollow");
            Response response;
            byte @Nullable [] body;
            try {
                response = this.dispatch(exchange);
                // Serialized in here, so a body Jackson rejects is answered like any other failure
                body = this.serialize(response);
            } catch (final HttpException exception) {
                response = error(exception.status(), exception.message());
                body = this.serialize(response);
            } catch (final Exception exception) {
                log.error("Failed to handle {} {}", exchange.getRequestMethod(), exchange.getRequestURI(), exception);
                response = error(500, "Internal server error");
                body = this.serialize(response);
            }
            send(exchange, response.status(), body);
        } catch (final IOException exception) {
            // Usually a client that went away, nothing left to answer
            log.debug("Failed to send the response", exception);
        }
    }

    private Response dispatch(final HttpExchange exchange) throws Exception {
        final var requested = exchange.getRequestMethod();
        // HEAD runs the GET route, the body is dropped when sending
        final var method = requested.equals("HEAD") ? "GET" : requested;
        final var segments = decode(exchange.getRequestURI().getRawPath());
        final var allowed = new TreeSet<String>();
        for (final var route : this.routes) {
            final var parameters = route.match(segments);
            if (parameters == null) {
                continue;
            }
            if (route.method.equals(method)) {
                authorize(route);
                return route.handler.handle(new Request(exchange, parameters));
            }
            allowed.add(route.method);
            if (route.method.equals("GET")) {
                allowed.add("HEAD");
            }
        }
        if (allowed.isEmpty()) {
            throw new HttpException(404, "Not found");
        }
        exchange.getResponseHeaders().set("Allow", String.join(", ", allowed));
        throw new HttpException(405, "Method not allowed");
    }

    /// Will read the credentials of the request once there are authenticated levels.
    private static void authorize(final Route route) {
        switch (route.access) {
            case PUBLIC -> {}
        }
    }

    private byte @Nullable [] serialize(final Response response) {
        return response.body() == null ? null : this.mapper.writeValueAsBytes(response.body());
    }

    private static void send(final HttpExchange exchange, final int status, final byte @Nullable [] body)
            throws IOException {
        if (body == null) {
            exchange.sendResponseHeaders(status, -1);
            return;
        }
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        if (exchange.getRequestMethod().equals("HEAD")) {
            // The JDK sends no length for a HEAD response, but it should tell the length of the GET one
            exchange.getResponseHeaders().set("Content-Length", String.valueOf(body.length));
            exchange.sendResponseHeaders(status, -1);
        } else {
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
        }
    }

    private static Response error(final int status, final String message) {
        return new Response(status, new ErrorBody(message));
    }

    /// Decodes each segment on its own, so an encoded slash stays inside its segment. A plus is literal in a path.
    private static List<String> decode(final String path) {
        final var raw = path.startsWith("/") ? path.substring(1) : path;
        final var segments = new ArrayList<String>();
        for (final var segment : raw.split("/", -1)) {
            segments.add(URLDecoder.decode(segment.replace("+", "%2B"), StandardCharsets.UTF_8));
        }
        return segments;
    }

    public record ErrorBody(String message) {}

    private record Route(String method, List<String> segments, Access access, RouteHandler handler) {

        private @Nullable Map<String, String> match(final List<String> path) {
            if (path.size() != this.segments.size()) {
                return null;
            }
            final var parameters = new HashMap<String, String>();
            for (int i = 0; i < path.size(); i++) {
                final var pattern = this.segments.get(i);
                final var segment = path.get(i);
                if (pattern.startsWith("{") && pattern.endsWith("}")) {
                    if (segment.isEmpty()) {
                        return null;
                    }
                    parameters.put(pattern.substring(1, pattern.length() - 1), segment);
                } else if (!pattern.equals(segment)) {
                    return null;
                }
            }
            return parameters;
        }
    }
}
