// SPDX-License-Identifier: MIT
package spike.server;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.sun.net.httpserver.HttpServer;
import com.xpdustry.nohorny.natives.NativeClassifier;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.github.bucket4j.Bucket;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import javax.imageio.ImageIO;
import org.bouncycastle.crypto.generators.Argon2BytesGenerator;
import org.bouncycastle.crypto.params.Argon2Parameters;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;
import spike.SpikePlugin;
import spike.api.Lifecycle;
import tools.jackson.databind.json.JsonMapper;

/** Only NativeClassifier.create/classify/close are copied from the production ViT lifecycle. */
public final class Embedded implements Lifecycle {
    private NativeClassifier classifier;
    private HttpServer http;
    private HikariDataSource pool;

    public void start(Path work) throws Exception {
        try {
            dependencies(work);
            SpikePlugin.memory("before-native");
            long begin = System.nanoTime();
            classifier = NativeClassifier.create(work.resolve("model_fp16.onnx"));
            System.out.printf("SPIKE native-model-load-ms=%.3f%n", (System.nanoTime() - begin) / 1e6);
            http = HttpServer.create(new InetSocketAddress("127.0.0.1", 18080), 0);
            http.createContext("/health", exchange -> {
                byte[] body = "ok".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                try (var out = exchange.getResponseBody()) { out.write(body); }
            });
            http.start();
            try (HttpClient client = HttpClient.newHttpClient()) {
                var response = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:18080/health")).build(),
                        HttpResponse.BodyHandlers.ofString());
                System.out.println("SPIKE HTTP " + http.getAddress() + " status=" + response.statusCode() + " body=" + response.body()
                        + " module=" + HttpServer.class.getModule().getName());
            }
        } catch (Throwable failure) {
            close();
            throw failure;
        }
    }

    private void dependencies(Path work) throws Exception {
        var config = new SQLiteConfig();
        config.setJournalMode(SQLiteConfig.JournalMode.WAL);
        var source = new SQLiteDataSource(config);
        source.setUrl("jdbc:sqlite:" + work.resolve("spike.db"));
        var hikari = new HikariConfig();
        hikari.setDataSource(source);
        hikari.setMaximumPoolSize(1);
        pool = new HikariDataSource(hikari);
        try (var connection = pool.getConnection(); var statement = connection.createStatement()) {
            try (var row = statement.executeQuery("PRAGMA journal_mode")) {
                row.next();
                System.out.println("SPIKE SQLITE version=" + connection.getMetaData().getDriverVersion()
                        + " journal=" + row.getString(1) + " source=" + SQLiteConfig.class.getProtectionDomain().getCodeSource().getLocation());
            }
        }
        var flyway = Flyway.configure().dataSource(pool).locations(new String[0]).javaMigrations(new V1__Spike()).load();
        System.out.println("SPIKE FLYWAY migrations=" + flyway.migrate().migrationsExecuted);
        try (var connection = pool.getConnection(); var statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO spike(value) VALUES ('wal')");
            try (var row = statement.executeQuery("SELECT count(*) FROM spike")) {
                row.next();
                System.out.println("SPIKE SQLITE rows=" + row.getLong(1));
            }
        }
        var mapper = JsonMapper.builder().build();
        String json = mapper.writeValueAsString(Map.of("ok", true));
        System.out.println("SPIKE JACKSON " + mapper.readTree(json));
        var cache = Caffeine.newBuilder().maximumSize(2).build();
        cache.put("ok", true);
        System.out.println("SPIKE CAFFEINE " + cache.getIfPresent("ok"));
        var bucket = Bucket.builder().addLimit(limit -> limit.capacity(1).refillGreedy(1, Duration.ofMinutes(1))).build();
        System.out.println("SPIKE BUCKET4J " + bucket.tryConsume(1) + "/" + bucket.tryConsume(1));
        var argon = new Argon2BytesGenerator();
        argon.init(new Argon2Parameters.Builder(Argon2Parameters.ARGON2_id).withSalt(new byte[16])
                .withMemoryAsKB(1024).withIterations(1).withParallelism(1).build());
        byte[] hash = new byte[32];
        argon.generateBytes("spike".toCharArray(), hash);
        System.out.println("SPIKE BOUNCYCASTLE argon2-bytes=" + hash.length);
    }

    public float[] classify(Path image) throws Exception {
        return classifier.classify(ImageIO.read(image.toFile()));
    }

    public void close() {
        if (http != null) { http.stop(0); http = null; }
        if (classifier != null) { classifier.close(); classifier = null; }
        if (pool != null) { pool.close(); pool = null; }
    }

    public static final class V1__Spike extends BaseJavaMigration {
        public void migrate(Context context) throws Exception {
            try (var statement = context.getConnection().createStatement()) {
                statement.executeUpdate("CREATE TABLE spike(value TEXT NOT NULL)");
            }
        }
    }
}
