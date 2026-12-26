package com.cloudbase.service.support;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AfterCommitTest {

    private final List<String> events = new ArrayList<>();
    private final TransactionTemplate transactions = new TransactionTemplate(new AbstractPlatformTransactionManager() {
        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            events.add("commit");
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            events.add("rollback");
        }
    });

    @Test
    void runsOnlyOnceTheRowsAreVisibleToOthers() {
        transactions.executeWithoutResult(tx -> {
            AfterCommit.run(() -> events.add("job"));
            events.add("work");
        });
        assertEquals(List.of("work", "commit", "job"), events);
    }

    @Test
    void neverRunsAfterARollback() {
        transactions.executeWithoutResult(tx -> {
            AfterCommit.run(() -> events.add("job"));
            tx.setRollbackOnly();
        });
        assertEquals(List.of("rollback"), events);
    }

    @Test
    void runsAtOnceWithoutATransaction() {
        AfterCommit.run(() -> events.add("job"));
        assertEquals(List.of("job"), events);
    }
}
