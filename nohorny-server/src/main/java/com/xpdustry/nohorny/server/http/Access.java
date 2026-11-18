// SPDX-License-Identifier: MIT
package com.xpdustry.nohorny.server.http;

/// Who may call a route, checked by the [HttpRouter] before the handler runs. The authenticated levels, like
/// Basic, Bearer or session ones, are added with the accounts.
public enum Access {
    PUBLIC
}
