package org.voxrox.mailbackend.core.config;

import java.sql.SQLException;
import java.sql.Statement;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;

import org.hibernate.Session;
import org.springframework.dao.DataAccessException;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.vendor.HibernateJpaDialect;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionDefinition;

/**
 * Takes SQLite's write lock as a transaction begins, unless the transaction is
 * read-only.
 * <p>
 * The driver begins every transaction as a reader, and SQLite gives a reader
 * its view of the database at its first read. Its first write is then refused
 * at once, without {@code busy_timeout}, when another connection holds the
 * write lock at that moment ({@code SQLITE_BUSY}) or has committed since that
 * read ({@code SQLITE_BUSY_SNAPSHOT}, where waiting could not make the old view
 * current). Most services read before they write, and up to four accounts sync
 * at once, so storing one account's messages failed whenever another account's
 * sync committed in that moment, and so did saving a contact or the body of a
 * message just opened. A transaction that starts with a write waits for the
 * lock like any other writer, and reads only after it has it.
 * <p>
 * The lock is taken by a write that matches no row, not by
 * {@code BEGIN IMMEDIATE} ({@code transaction_mode} in the driver). The driver
 * marks the connection as being in a transaction before it runs its
 * {@code BEGIN}, so one that runs out of {@code busy_timeout} would put a
 * connection into the pool that skips the next {@code BEGIN}; and it begins the
 * next transaction right inside every commit. A statement that fails leaves an
 * ordinary open transaction, which is rolled back.
 * <p>
 * What this asks of the code: a transaction that only reads says
 * {@code readOnly = true}, or it queues behind the writers, and none waits for
 * the network or for a lock (docs/CONCURRENCY.md, rule 3).
 */
public class WriteLockFirstTransactionManager extends JpaTransactionManager {

    private static final long serialVersionUID = 1L;

    /** Any table would do: the lock covers the whole database. */
    private static final String TAKE_WRITE_LOCK = "UPDATE accounts SET id = id WHERE 0";

    @Override
    public void afterPropertiesSet() {
        // It takes the dialect of the entity manager factory, so ours goes in after.
        super.afterPropertiesSet();
        setJpaDialect(new WriteLockFirstDialect());
    }

    /**
     * Passes a lost lock on as the data-access exception a statement would have
     * thrown, which is what {@code dbWriteRetryTemplate} retries and what callers
     * catch, rather than as a transaction that could not be created.
     */
    @Override
    protected void doBegin(Object transaction, TransactionDefinition definition) {
        try {
            super.doBegin(transaction, definition);
        } catch (CannotCreateTransactionException e) {
            if (e.getCause() instanceof DataAccessException lockNotTaken) {
                throw lockNotTaken;
            }
            throw e;
        }
    }

    private static final class WriteLockFirstDialect extends HibernateJpaDialect {

        private static final long serialVersionUID = 1L;

        @Override
        public Object beginTransaction(EntityManager entityManager, TransactionDefinition definition)
                throws PersistenceException, SQLException {
            Object transactionData = super.beginTransaction(entityManager, definition);
            if (!definition.isReadOnly()) {
                takeWriteLock(entityManager.unwrap(Session.class));
            }
            return transactionData;
        }

        private void takeWriteLock(Session session) {
            try {
                session.doWork(connection -> {
                    try (Statement statement = connection.createStatement()) {
                        statement.executeUpdate(TAKE_WRITE_LOCK);
                    }
                });
            } catch (RuntimeException e) {
                DataAccessException translated = translateExceptionIfPossible(e);
                throw translated != null ? translated : e;
            }
        }
    }
}
