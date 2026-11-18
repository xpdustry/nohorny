// SPDX-License-Identifier: MIT
package com.xpdustry.nohorny.server.http;

/// Thrown by a handler to answer with an error status, the message is sent to the client as is.
public final class HttpException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final String message;

    public HttpException(final int status, final String message) {
        super(message);
        this.status = status;
        this.message = message;
    }

    /// Never `null`, unlike [#getMessage()].
    public String message() {
        return this.message;
    }

    public int status() {
        return this.status;
    }
}
