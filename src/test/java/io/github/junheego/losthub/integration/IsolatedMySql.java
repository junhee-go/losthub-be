package io.github.junheego.losthub.integration;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.*;
import java.sql.*;
import java.time.Duration;
import java.util.Comparator;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

final class IsolatedMySql implements AutoCloseable {
    private final Path root = Path.of("build", "integration").toAbsolutePath().normalize();
    private Path directory;
    private Process process;
    private String url;
    private String password = "";

    IsolatedMySql() throws Exception {
        String raw = System.getenv("LOSTHUB_TEST_MYSQLD");
        if (raw == null || !Files.isRegularFile(Path.of(raw))) {
            throw new IllegalStateException("LOSTHUB_TEST_MYSQLD must point to a local mysqld executable. Remote DB URLs are not accepted.");
        }
        Path executable = Path.of(raw).toAbsolutePath().normalize();
        Files.createDirectories(root);
        directory = Files.createTempDirectory(root, "losthub-mysql-");
        try {
            Path data = directory.resolve("data");
            var init = new ProcessBuilder(executable.toString(), "--no-defaults", "--no-monitor", "--initialize-insecure",
                    "--basedir=" + executable.getParent().getParent(), "--datadir=" + data)
                    .redirectErrorStream(true).redirectOutput(directory.resolve("initialize.log").toFile()).start();
            if (!init.waitFor(90, TimeUnit.SECONDS)) {
                init.destroyForcibly(); init.waitFor(10, TimeUnit.SECONDS);
                throw new IOException("Isolated MySQL initialization timed out; inspect build/integration logs.");
            }
            if (init.exitValue() != 0) throw new IOException("Isolated MySQL initialization failed; inspect build/integration logs.");
            int port;
            try (var socket = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))) { port = socket.getLocalPort(); }
            url = "jdbc:mysql://127.0.0.1:" + port + "/?useSSL=false&allowPublicKeyRetrieval=true&connectTimeout=1000&socketTimeout=5000";
            process = new ProcessBuilder(executable.toString(), "--no-defaults", "--no-monitor", "--basedir=" + executable.getParent().getParent(),
                    "--datadir=" + data, "--bind-address=127.0.0.1", "--port=" + port, "--mysqlx=OFF",
                    "--skip-log-bin", "--performance-schema=OFF", "--innodb-buffer-pool-size=32M",
                    "--max-connections=25", "--log-error=" + directory.resolve("server.log"))
                    .redirectErrorStream(true).redirectOutput(directory.resolve("console.log").toFile()).start();
            long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
            boolean ready = false;
            String lastFailure = "none";
            while (process.isAlive() && System.nanoTime() < deadline) {
                try (var c = connect()) {
                    password = "it-" + UUID.randomUUID();
                    try (var s = c.prepareStatement("ALTER USER 'root'@'localhost' IDENTIFIED BY ?")) {
                        s.setString(1, password); s.executeUpdate();
                    }
                    ready = true; break;
                } catch (SQLException retry) {
                    lastFailure = retry.getSQLState() + "/" + retry.getErrorCode();
                    password = ""; Thread.sleep(200);
                }
            }
            if (!ready) throw new IOException("Isolated MySQL did not become ready; last SQL state/code=" + lastFailure);
            try (var c = connect(); var s = c.createStatement(); var r = s.executeQuery("SELECT VERSION()")) {
                r.next(); System.out.println("Isolated MySQL version: " + r.getString(1));
            }
        } catch (Exception failure) {
            try { close(); } catch (Exception cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    private Connection connect() throws SQLException { return DriverManager.getConnection(url, "root", password); }

    HikariDataSource schema() throws SQLException {
        String name = "losthub_it_" + UUID.randomUUID().toString().replace("-", "");
        if (!name.matches("losthub_it_[a-f0-9]{32}")) throw new IllegalStateException("Unsafe generated schema name.");
        try (var c = connect(); var s = c.createStatement()) {
            s.execute("CREATE DATABASE `" + name + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        }
        var config = new HikariConfig();
        config.setJdbcUrl(url.replace("/?", "/" + name + "?"));
        config.setUsername("root"); config.setPassword(password);
        config.setMaximumPoolSize(12); config.setMinimumIdle(1);
        config.setConnectionTimeout(10_000);
        return new HikariDataSource(config);
    }

    @Override public void close() throws Exception {
        if (process != null && process.isAlive()) {
            boolean shutdownRequested = false;
            try (var c = connect(); var s = c.createStatement()) { s.execute("SHUTDOWN"); shutdownRequested = true; }
            catch (SQLException ignored) { }
            if (!shutdownRequested) process.destroyForcibly();
            if (!process.waitFor(20, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                if (!process.waitFor(10, TimeUnit.SECONDS)) throw new IOException("Owned test MySQL process still running; data retained.");
            }
        }
        if (directory != null && Files.exists(directory)) {
            Path target = directory.toAbsolutePath().normalize();
            if (!root.equals(target.getParent()) || !target.getFileName().toString().startsWith("losthub-mysql-")) {
                throw new IllegalStateException("Refusing to remove an unowned MySQL directory.");
            }
            for (int attempt = 0; attempt < 20; attempt++) {
                try (var paths = Files.walk(target)) {
                    for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
                    break;
                } catch (IOException locked) {
                    if (attempt == 19) throw locked;
                    Thread.sleep(200);
                }
            }
            System.out.println("Owned test MySQL process stopped and temporary data directory removed.");
        }
    }
}
