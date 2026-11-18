// SPDX-License-Identifier: MIT
package com.xpdustry.nohorny.server.standalone;

import com.xpdustry.nohorny.common.server.NoHornyServerConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.MissingNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/// The settings of the standalone server, read from an optional YAML file then overridden by the environment.
/// Each key has a variable named after it, like `NOHORNY_HTTP_PORT` for `http.port`.
///
/// ```yaml
/// http:
///   host: 127.0.0.1
///   port: 8080
/// data-directory: data
/// ```
record StandaloneConfig(NoHornyServerConfig server, Path directory) {

    static StandaloneConfig load(final Path file, final Map<String, String> environment) {
        final JsonNode root =
                Files.exists(file) ? YAMLMapper.builder().build().readTree(file) : MissingNode.getInstance();
        final var source = new Source(root, environment);
        final var http = new NoHornyServerConfig.Http(
                source.get("http.host", NoHornyServerConfig.Http.DEFAULT.host()),
                Integer.parseInt(source.get("http.port", String.valueOf(NoHornyServerConfig.Http.DEFAULT.port()))));
        return new StandaloneConfig(new NoHornyServerConfig(http), Path.of(source.get("data-directory", "data")));
    }

    private record Source(JsonNode root, Map<String, String> environment) {

        private String get(final String key, final String fallback) {
            final var variable =
                    "NOHORNY_" + key.toUpperCase(Locale.ROOT).replace('.', '_').replace('-', '_');
            final var override = this.environment.get(variable);
            if (override != null) {
                return override;
            }
            final var node = this.root.at("/" + key.replace('.', '/'));
            return node.isMissingNode() || node.isNull() ? fallback : node.asString();
        }
    }
}
