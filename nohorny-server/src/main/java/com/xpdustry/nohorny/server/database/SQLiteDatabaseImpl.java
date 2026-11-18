// SPDX-License-Identifier: MIT
package com.xpdustry.nohorny.server.database;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.intellij.lang.annotations.Language;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.sqlite.SQLiteConfig;

/// The transactions are opened with SQL rather than by turning off the auto-commit of the connections: the SQLite
/// driver would begin the next transaction as soon as one ends, so every idle connection would hold one.
///
/// SQLite has a single writer, so a single write connection guarded by the writer lock is all a pool would give,
/// and a few read connections cover the readers of the handful of servers this serves.
public final class SQLiteDatabaseImpl implements SQLiteDatabase, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(SQLiteDatabaseImpl.class);
    private static final ScopedValue<TransactionImpl> HANDLE = ScopedValue.newInstance();
    private static final int READERS = 4;
    private static final long CLOSE_TIMEOUT_SECONDS = 10;

    private final String url;
    private final SQLiteConfig config;

    // Released after the callbacks, so no other write sneaks in before the cleanup of a committed transaction.
    private final ReentrantLock writer = new ReentrantLock();
    private final Slot writeSlot = new Slot(false);
    private final BlockingQueue<Slot> readSlots = new ArrayBlockingQueue<>(READERS);
    private volatile boolean closed = false;

    private SQLiteDatabaseImpl(final Path file) {
        this.url = "jdbc:sqlite:" + file.toAbsolutePath();
        this.config = new SQLiteConfig();
        this.config.setJournalMode(SQLiteConfig.JournalMode.WAL);
        // Durable enough with WAL, a power loss can only lose the last commits, never corrupt the database
        this.config.setSynchronous(SQLiteConfig.SynchronousMode.NORMAL);
        this.config.enforceForeignKeys(true);
        // Mostly for the checkpoints, the writers already wait on the writer lock rather than on SQLite
        this.config.setBusyTimeout(5_000);
        for (int i = 0; i < READERS; i++) {
            this.readSlots.add(new Slot(true));
        }
    }

    /// Opens the database file, creating it if needed, and runs the setup script.
    public static SQLiteDatabaseImpl open(final Path file) {
        final var database = new SQLiteDatabaseImpl(file);
        try {
            database.setup();
        } catch (final RuntimeException | Error throwable) {
            database.close();
            throw throwable;
        }
        return database;
    }

    /// Like nucleus, the schema is a single idempotent script rather than migrations, so it runs on every start.
    private void setup() {
        final String script;
        try (final var stream = SQLiteDatabaseImpl.class.getResourceAsStream("setup.sql")) {
            if (stream == null) {
                throw new IllegalStateException("The setup script is missing");
            }
            script = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (final IOException exception) {
            throw new UncheckedIOException("Failed to read the setup script", exception);
        }
        // The driver rejects the statements made of comments only
        final var statements = script.lines()
                .filter(line -> !line.strip().startsWith("--"))
                .collect(Collectors.joining("\n"))
                .split(";", -1);
        this.withTransaction(transaction -> {
            try (final var batch = ((TransactionImpl) transaction).connection.createStatement()) {
                for (final var statement : statements) {
                    if (!statement.isBlank()) {
                        batch.addBatch(statement.strip());
                    }
                }
                batch.executeBatch();
            }
            return Boolean.TRUE;
        });
    }

    @Override
    public <R> R withTransaction(final SQLFunction<Transaction, R> function) {
        final var current = this.current();
        if (current != null) {
            if (current.readOnly) {
                throw new IllegalStateException("A write transaction cannot join a read transaction");
            }
            return join(current, function);
        }
        // Only a callback holds the lock outside a transaction. Its write would commit between the transaction and
        // the rest of its callbacks, which could then delete a file the new write references.
        if (this.writer.isHeldByCurrentThread()) {
            throw new IllegalStateException("A transaction callback cannot open a write transaction");
        }
        this.requireOpen();
        this.writer.lock();
        try {
            return this.run("BEGIN IMMEDIATE", this.writeSlot, function);
        } finally {
            this.writer.unlock();
        }
    }

    @Override
    public <R> R withReadTransaction(final SQLFunction<Transaction, R> function) {
        final var current = this.current();
        if (current != null) {
            return join(current, function);
        }
        this.requireOpen();
        final Slot slot;
        try {
            slot = this.readSlots.take();
        } catch (final InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for a read connection", exception);
        }
        try {
            return this.run("BEGIN DEFERRED", slot, function);
        } finally {
            this.readSlots.add(slot);
        }
    }

    /// Waits for the transactions in flight, then closes the connections, which checkpoints the WAL into the file.
    @Override
    public void close() {
        if (this.closed) {
            return;
        }
        this.closed = true;
        try {
            if (this.writer.tryLock(CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                try {
                    this.writeSlot.discard();
                } finally {
                    this.writer.unlock();
                }
            } else {
                log.warn("A write transaction is still running, closing the database without it");
            }
            final var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(CLOSE_TIMEOUT_SECONDS);
            final var drained = new ArrayList<Slot>(READERS);
            for (int i = 0; i < READERS; i++) {
                final var slot = this.readSlots.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
                if (slot == null) {
                    log.warn("A read transaction is still running, closing the database without it");
                    break;
                }
                slot.discard();
                drained.add(slot);
            }
            // Given back, so a reader that got past the check before the close wakes up and fails on it
            this.readSlots.addAll(drained);
        } catch (final InterruptedException exception) {
            Thread.currentThread().interrupt();
            log.warn("Interrupted while closing the database", exception);
        }
    }

    private void requireOpen() {
        if (this.closed) {
            throw new IllegalStateException("The database is closed");
        }
    }

    private @Nullable TransactionImpl current() {
        return HANDLE.isBound() && HANDLE.get().database == this ? HANDLE.get() : null;
    }

    /// Runs the callbacks once the connection is released, so they can open read transactions of their own.
    private <R> R run(final String begin, final Slot slot, final SQLFunction<Transaction, R> function) {
        final var callbacks = new Callbacks();
        final R result;
        try {
            result = this.transact(begin, slot, callbacks, function);
        } catch (final Throwable throwable) {
            runAll(callbacks.rollback);
            throw throwable;
        }
        runAll(callbacks.commit);
        return result;
    }

    /// A connection that could not roll back is discarded, it may still hold a transaction.
    private <R> R transact(
            final String begin,
            final Slot slot,
            final Callbacks callbacks,
            final SQLFunction<Transaction, R> function) {
        this.requireOpen();
        try {
            final var connection = slot.connection();
            execute(connection, begin);
            final var transaction = new TransactionImpl(this, connection, slot.reader, callbacks);
            try {
                final var result = ScopedValue.where(HANDLE, transaction).call(() -> function.apply(transaction));
                if (transaction.rollbackOnly) {
                    throw new IllegalStateException("A joined call failed, the transaction was rolled back");
                }
                execute(connection, "COMMIT");
                return result;
            } catch (final Throwable throwable) {
                try {
                    execute(connection, "ROLLBACK");
                } catch (final SQLException exception) {
                    slot.discard();
                    throwable.addSuppressed(exception);
                }
                throw throwable;
            }
        } catch (final SQLException exception) {
            throw new RuntimeException("Failed to run a transaction", exception);
        } finally {
            // A transaction that ran while closing must not leave its connection open
            if (this.closed) {
                slot.discard();
            }
        }
    }

    /// A connection opened on first use, and again after it was discarded.
    private final class Slot {

        private final boolean reader;
        private @Nullable Connection connection;

        private Slot(final boolean reader) {
            this.reader = reader;
        }

        private Connection connection() throws SQLException {
            var connection = this.connection;
            if (connection == null) {
                connection = SQLiteDatabaseImpl.this.config.createConnection(SQLiteDatabaseImpl.this.url);
                // So a statement that writes fails instead of skipping the writer lock
                if (this.reader) {
                    try {
                        execute(connection, "PRAGMA query_only = ON");
                    } catch (final SQLException exception) {
                        try {
                            connection.close();
                        } catch (final SQLException suppressed) {
                            exception.addSuppressed(suppressed);
                        }
                        throw exception;
                    }
                }
                this.connection = connection;
            }
            return connection;
        }

        private void discard() {
            final var connection = this.connection;
            if (connection == null) {
                return;
            }
            this.connection = null;
            try {
                connection.close();
            } catch (final SQLException exception) {
                log.warn("Failed to close a connection", exception);
            }
        }
    }

    /// A failing call rolls the whole transaction back, even when the caller catches its exception, like Spring did.
    private static <R> R join(final TransactionImpl transaction, final SQLFunction<Transaction, R> function) {
        try {
            return function.apply(transaction);
        } catch (final SQLException exception) {
            transaction.rollbackOnly = true;
            throw new RuntimeException("Failed to run a joined transaction", exception);
        } catch (final RuntimeException | Error throwable) {
            transaction.rollbackOnly = true;
            throw throwable;
        }
    }

    private static void execute(final Connection connection, final String statement) throws SQLException {
        try (final var prepared = connection.createStatement()) {
            prepared.execute(statement);
        }
    }

    private static void runAll(final Queue<Runnable> actions) {
        for (final var action : actions) {
            try {
                action.run();
            } catch (final RuntimeException exception) {
                log.error("A transaction callback failed", exception);
            }
        }
    }

    /// Concurrent, the scoped children of a transaction register theirs alongside it.
    private static final class Callbacks {
        private final Queue<Runnable> commit = new ConcurrentLinkedQueue<>();
        private final Queue<Runnable> rollback = new ConcurrentLinkedQueue<>();
    }

    private static final class TransactionImpl implements Transaction {

        private final SQLiteDatabaseImpl database;
        private final Connection connection;
        private final boolean readOnly;
        private final Callbacks callbacks;
        private volatile boolean rollbackOnly = false;

        private TransactionImpl(
                final SQLiteDatabaseImpl database,
                final Connection connection,
                final boolean readOnly,
                final Callbacks callbacks) {
            this.database = database;
            this.connection = connection;
            this.readOnly = readOnly;
            this.callbacks = callbacks;
        }

        @SuppressWarnings("SqlSourceToSinkFlow")
        @Override
        public StatementBuilder prepareStatement(final @Language("SQL") String statement) throws SQLException {
            return new StatementBuilderImpl(this.connection.prepareStatement(statement));
        }

        @Override
        public void afterCommit(final Runnable action) {
            this.requireWrite();
            this.callbacks.commit.add(action);
        }

        @Override
        public void afterRollback(final Runnable action) {
            this.requireWrite();
            this.callbacks.rollback.add(action);
        }

        private void requireWrite() {
            if (this.readOnly) {
                throw new IllegalStateException("Only the write transactions have callbacks");
            }
        }
    }

    private static final class StatementBuilderImpl implements StatementBuilder {

        private final PreparedStatement statement;
        private int index = 1;
        private boolean batched = false;

        private StatementBuilderImpl(final PreparedStatement statement) {
            this.statement = statement;
        }

        @Override
        public StatementBuilderImpl bind(final @Nullable String value) throws SQLException {
            if (value == null) {
                this.statement.setNull(this.index, Types.VARCHAR);
            } else {
                this.statement.setString(this.index, value);
            }
            this.index++;
            return this;
        }

        @Override
        public StatementBuilderImpl bind(final int value) throws SQLException {
            this.statement.setInt(this.index, value);
            this.index++;
            return this;
        }

        @Override
        public StatementBuilderImpl bind(final long value) throws SQLException {
            this.statement.setLong(this.index, value);
            this.index++;
            return this;
        }

        @Override
        public StatementBuilderImpl bind(final boolean value) throws SQLException {
            this.statement.setBoolean(this.index, value);
            this.index++;
            return this;
        }

        @Override
        public StatementBuilderImpl bind(final double value) throws SQLException {
            this.statement.setDouble(this.index, value);
            this.index++;
            return this;
        }

        @Override
        public StatementBuilderImpl bind(final @Nullable Double value) throws SQLException {
            if (value == null) {
                this.statement.setNull(this.index, Types.DOUBLE);
                this.index++;
                return this;
            }
            return this.bind(value.doubleValue());
        }

        @Override
        public StatementBuilderImpl bind(final Instant value) throws SQLException {
            return this.bind(value.toEpochMilli());
        }

        @Override
        public StatementBuilderImpl bind(final @Nullable Enum<?> value) throws SQLException {
            return this.bind(value == null ? null : value.name());
        }

        @Override
        public <T> StatementBuilderExecute batch(
                final Iterable<T> values, final SQLBiConsumer<StatementValueBinder<?>, T> consumer)
                throws SQLException {
            this.batched = true;
            for (final var value : values) {
                consumer.accept(this, value);
                this.index = 1;
                this.statement.addBatch();
            }
            return this;
        }

        @Override
        public <T> List<T> executeSelect(final SQLFunction<ResultSet, T> mapper) throws SQLException {
            try (this.statement;
                    final var result = this.statement.executeQuery()) {
                final var list = new ArrayList<T>();
                while (result.next()) {
                    list.add(mapper.apply(result));
                }
                return list;
            }
        }

        @Override
        public <T> Optional<T> executeSingleSelect(final SQLFunction<ResultSet, T> mapper) throws SQLException {
            try (this.statement;
                    final var result = this.statement.executeQuery()) {
                if (!result.next()) {
                    return Optional.empty();
                }
                final var value = mapper.apply(result);
                if (result.next()) {
                    throw new IllegalStateException("Got more than one result");
                }
                return Optional.of(value);
            }
        }

        @Override
        public int executeUpdate() throws SQLException {
            try (this.statement) {
                return this.batched
                        ? IntStream.of(this.statement.executeBatch()).sum()
                        : this.statement.executeUpdate();
            }
        }

        @Override
        public boolean executeSingleUpdate() throws SQLException {
            final var result = this.executeUpdate();
            return switch (result) {
                case 0 -> false;
                case 1 -> true;
                default -> throw new IllegalStateException("Multiple rows updated, expected 0 or 1, got " + result);
            };
        }
    }
}
