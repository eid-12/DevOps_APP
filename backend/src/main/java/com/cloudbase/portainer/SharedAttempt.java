package com.cloudbase.portainer;

import reactor.core.publisher.Mono;

import java.util.function.Supplier;

/**
 * Makes sure something exists once, however many deploys ask for it at the same moment. Without it two of them would
 * both find a platform container missing, both create it, and one deploy would fail over the name being taken.
 */
final class SharedAttempt<T> {

    private final Supplier<Mono<T>> work;
    private Mono<T> underWay;

    SharedAttempt(Supplier<Mono<T>> work) {
        this.work = work;
    }

    /** Joins the attempt under way, or starts one. */
    Mono<T> join() {
        return Mono.defer(this::current);
    }

    private synchronized Mono<T> current() {
        if (underWay == null) {
            // Cleared before the result is passed on, so whoever has it and asks again gets a fresh look.
            underWay = work.get().doOnTerminate(this::clear).cache();
        }
        return underWay;
    }

    private synchronized void clear() {
        underWay = null;
    }
}
