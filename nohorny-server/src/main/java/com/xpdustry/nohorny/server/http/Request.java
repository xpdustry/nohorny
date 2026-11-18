// SPDX-License-Identifier: MIT
package com.xpdustry.nohorny.server.http;

import com.sun.net.httpserver.HttpExchange;
import java.util.Map;

/// @param parameters the decoded path parameters, by the names of the route pattern
public record Request(HttpExchange exchange, Map<String, String> parameters) {

    /// @throws IllegalArgumentException if the route pattern has no such parameter, a bug of the route
    public String parameter(final String name) {
        final var value = this.parameters.get(name);
        if (value == null) {
            throw new IllegalArgumentException("The route has no parameter named " + name);
        }
        return value;
    }
}
