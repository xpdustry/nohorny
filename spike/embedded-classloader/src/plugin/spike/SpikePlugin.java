// SPDX-License-Identifier: MIT
package spike;

import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.net.URL;
import java.net.URI;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import mindustry.Vars;
import mindustry.mod.Plugin;
import spike.api.Lifecycle;

public final class SpikePlugin extends Plugin {
    private static final List<String> PROBES = List.of("org.sqlite.SQLiteDataSource", "org.sqlite.SQLiteConfig",
            "tools.jackson.databind.json.JsonMapper", "com.fasterxml.jackson.annotation.JsonCreator",
            "org.flywaydb.core.Flyway", "org.bouncycastle.jce.provider.BouncyCastleProvider",
            "io.github.bucket4j.Bucket", "com.github.benmanes.caffeine.cache.Caffeine",
            "com.zaxxer.hikari.HikariDataSource", "org.slf4j.LoggerFactory");

    @Override
    public void init() {
        // Let Mindustry finish initializing and host its map before the experiment.
        new Thread(() -> {
            try {
                Thread.sleep(2000);
                run();
                System.out.println("SPIKE COMPLETE");
                System.exit(0);
            } catch (Throwable failure) {
                failure.printStackTrace();
                System.out.println("SPIKE FAILED");
                System.exit(1);
            }
        }, "embedded-spike").start();
    }

    private void run() throws Exception {
        Path work = Path.of(System.getProperty("spike.work")).toAbsolutePath();
        Files.createDirectories(work.resolve("cache"));
        System.out.println("SPIKE JVM " + System.getProperty("java.runtime.version")
                + " args=" + ManagementFactory.getRuntimeMXBean().getInputArguments()
                + " hosted=" + Vars.net.server() + " pluginLoader=" + getClass().getClassLoader()
                + " parent=" + getClass().getClassLoader().getParent());
        for (String name : PROBES) probe("parent", getClass().getClassLoader(), name);
        ArrayList<URL> urls = new ArrayList<>();
        urls.add(work.resolve("child.jar").toUri().toURL());
        try (InputStream manifest = getClass().getResourceAsStream("/artifacts.txt")) {
            for (String line : new String(manifest.readAllBytes()).split("\\R")) {
                if (line.isBlank()) continue;
                String[] parts = line.split("\\t");
                Path target = work.resolve("cache").resolve(parts[0]);
                if (!Files.exists(target)) {
                    System.out.println("SPIKE DOWNLOAD " + parts[1]);
                    try (InputStream in = URI.create(parts[1]).toURL().openStream()) {
                        Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
                    }
                }
                urls.add(target.toUri().toURL());
            }
        }
        memory("before-child");
        try (URLClassLoader first = loader(urls)) {
            Thread.currentThread().setContextClassLoader(first);
            for (String name : PROBES) probe("child", first, name);
            Lifecycle server = (Lifecycle) first.loadClass("spike.server.Embedded").getConstructor().newInstance();
            long begin = System.nanoTime();
            server.start(work);
            System.out.printf("SPIKE first-start-ms=%.3f%n", (System.nanoTime() - begin) / 1e6);
            memory("after-model");
            Path image = work.resolve("test.jpg");
            double[] times = new double[50];
            for (int i = 0; i < times.length; i++) {
                begin = System.nanoTime();
                float[] result = server.classify(image);
                times[i] = (System.nanoTime() - begin) / 1e6;
                System.out.printf("SPIKE infer=%d ms=%.3f scores=%s%n", i + 1, times[i], Arrays.toString(result));
            }
            memory("after-50");
            double[] sorted = times.clone();
            Arrays.sort(sorted);
            System.out.printf("SPIKE inference-ms first=%.3f mean=%.3f p50=%.3f p95=%.3f min=%.3f max=%.3f%n",
                    times[0], Arrays.stream(times).average().orElseThrow(), sorted[24], sorted[47], sorted[0], sorted[49]);
            server.close();
            memory("after-stop");
            // Restart the actual lifecycle object with the SAME loader and port.
            server.start(work);
            System.out.println("SPIKE same-loader-restart scores=" + Arrays.toString(server.classify(image)));
            memory("same-loader-restarted");
            server.close();
            // Keep the first loader live: this tests simultaneous distinct native owners, not a GC race.
            try (URLClassLoader second = loader(urls)) {
                Thread.currentThread().setContextClassLoader(second);
                Class<?> native1 = first.loadClass("com.xpdustry.nohorny.natives.NativeClassifier");
                Class<?> native2 = second.loadClass(native1.getName());
                System.out.println("SPIKE second-loader distinct-native-class=" + (native1 != native2));
                Lifecycle replacement = (Lifecycle) second.loadClass("spike.server.Embedded").getConstructor().newInstance();
                replacement.start(work);
                System.out.println("SPIKE second-loader-restart scores=" + Arrays.toString(replacement.classify(image)));
                memory("second-loader-restarted");
                replacement.close();
            }
        } finally {
            Thread.currentThread().setContextClassLoader(getClass().getClassLoader());
        }
        memory("after-loaders-closed");
    }

    private URLClassLoader loader(List<URL> urls) {
        return new URLClassLoader(urls.toArray(URL[]::new), getClass().getClassLoader()) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                // Opt-in experiment: isolate owned libraries, while keeping SQLite,
                // the common lifecycle API, Mindustry and JDK classes in their parent.
                boolean owned = List.of("spike.server.", "com.xpdustry.nohorny.natives.", "tools.jackson.",
                        "com.fasterxml.jackson.annotation.", "org.flywaydb.", "org.bouncycastle.",
                        "io.github.bucket4j.", "com.github.benmanes.caffeine.", "com.zaxxer.hikari.")
                        .stream().anyMatch(name::startsWith);
                if (!Boolean.getBoolean("spike.childFirst") || !owned) return super.loadClass(name, resolve);
                synchronized (getClassLoadingLock(name)) {
                    Class<?> type = findLoadedClass(name);
                    if (type == null) {
                        try { type = findClass(name); }
                        catch (ClassNotFoundException missing) { return super.loadClass(name, resolve); }
                    }
                    if (resolve) resolveClass(type);
                    return type;
                }
            }
        };
    }

    private static void probe(String scope, ClassLoader loader, String name) {
        try {
            Class<?> type = Class.forName(name, false, loader);
            System.out.println("SPIKE CLASS " + scope + " " + name + " loader=" + type.getClassLoader()
                    + " source=" + type.getProtectionDomain().getCodeSource().getLocation());
        } catch (ClassNotFoundException missing) {
            System.out.println("SPIKE CLASS " + scope + " " + name + " ABSENT");
        }
    }

    public static void memory(String phase) throws Exception {
        System.gc();
        Thread.sleep(200);
        var heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        var status = Files.readAllLines(Path.of("/proc/self/status"));
        System.out.println("SPIKE MEMORY " + phase + " "
                + status.stream().filter(line -> line.startsWith("VmRSS:")).findFirst().orElseThrow()
                + " heap-used-MiB=" + heap.getUsed() / 1048576.0 + " heap-committed-MiB=" + heap.getCommitted() / 1048576.0);
        System.out.println("SPIKE MAPS " + phase + " " + Files.readAllLines(Path.of("/proc/self/maps")).stream()
                .filter(line -> line.matches(".*/nohorny-[^/]+\\.(so|dll|dylib)"))
                .map(line -> line.substring(line.lastIndexOf(' ') + 1)).distinct().toList());
    }
}
