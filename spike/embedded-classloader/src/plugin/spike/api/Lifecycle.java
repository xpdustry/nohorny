// SPDX-License-Identifier: MIT
package spike.api;

import java.nio.file.Path;

/** Stand-in for the lifecycle contract that would live in nohorny-common. */
public interface Lifecycle extends AutoCloseable {
    void start(Path work) throws Exception;
    float[] classify(Path image) throws Exception;
    void close();
}
