// SPDX-License-Identifier: MIT
package com.xpdustry.nohorny.server.http;

import org.jspecify.annotations.Nullable;

/// @param body serialized to JSON, or `null` for an empty response
public record Response(int status, @Nullable Object body) {

    public static Response ok(final Object body) {
        return new Response(200, body);
    }

    public static Response noContent() {
        return new Response(204, null);
    }
}
