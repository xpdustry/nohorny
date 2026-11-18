// SPDX-License-Identifier: MIT
package com.xpdustry.nohorny.server;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

final class Version {

    /// Read from a resource Gradle fills in, the manifest of the jar is lost when the standalone shades it.
    static final String VALUE = read();

    private Version() {}

    private static String read() {
        try (final var stream = Version.class.getResourceAsStream("version.txt")) {
            if (stream == null) {
                throw new IllegalStateException("The version resource is missing");
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (final IOException exception) {
            throw new UncheckedIOException("Failed to read the version", exception);
        }
    }
}
