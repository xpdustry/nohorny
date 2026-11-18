// SPDX-License-Identifier: MIT
package com.xpdustry.nohorny.server.http;

@FunctionalInterface
public interface RouteHandler {

    /// Throws an [HttpException] to answer with an error, any other exception is answered with a 500.
    Response handle(Request request) throws Exception;
}
