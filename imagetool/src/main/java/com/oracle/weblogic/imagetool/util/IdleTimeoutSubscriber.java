// Copyright (c) 2026, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.util;

import java.io.InterruptedIOException;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Bounds time waiting for response data, not total download time. JDK request timeouts alone do not
 * protect reads after response headers arrive. Large patch downloads may legitimately take hours.
 */
final class IdleTimeoutSubscriber<T> implements HttpResponse.BodySubscriber<T> {
    private static final ScheduledThreadPoolExecutor TIMER = timer();
    private final HttpResponse.BodySubscriber<T> delegate;
    private final Duration timeout;
    private Flow.Subscription subscription;
    private ScheduledFuture<?> alarm;
    private boolean complete;
    private boolean aborted;
    private long lastProgress;
    private long bytesReceived;

    IdleTimeoutSubscriber(HttpResponse.BodySubscriber<T> delegate, Duration timeout) {
        this.delegate = delegate;
        this.timeout = timeout;
    }

    private static ScheduledThreadPoolExecutor timer() {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, task -> {
            Thread thread = new Thread(task, "imagetool-http-timeout");
            thread.setDaemon(true);
            return thread;
        });
        executor.setRemoveOnCancelPolicy(true);
        return executor;
    }

    @Override
    public CompletionStage<T> getBody() {
        return delegate.getBody();
    }

    @Override
    public synchronized void onSubscribe(Flow.Subscription value) {
        subscription = value;
        if (aborted) {
            delegate.onSubscribe(value);
            onError(new InterruptedIOException("HTTP response interrupted"));
            value.cancel();
            return;
        }
        resetAlarm();
        delegate.onSubscribe(value);
    }

    @Override
    public synchronized void onNext(List<ByteBuffer> item) {
        if (!complete) {
            for (ByteBuffer buffer : item) {
                bytesReceived += buffer.remaining();
            }
            resetAlarm();
            delegate.onNext(item);
        }
    }

    @Override
    public synchronized void onError(Throwable failure) {
        if (!complete) {
            finish();
            delegate.onError(failure);
        }
    }

    @Override
    public synchronized void onComplete() {
        if (!complete) {
            finish();
            delegate.onComplete();
        }
    }

    private void resetAlarm() {
        if (timeout.isZero()) {
            return;
        }
        lastProgress = System.nanoTime();
        if (alarm != null) {
            alarm.cancel(false);
        }
        alarm = TIMER.schedule(this::expired, timeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    private synchronized void expired() {
        // A cancelled timer may already be running and waiting for this monitor while onNext resets it.
        if (!complete && System.nanoTime() - lastProgress >= timeout.toNanos()) {
            // Report our cause BEFORE cancellation: cancelling first can synchronously replace it with
            // the JDK's misleading "fixed content-length ... bytes received" exception.
            try {
                onError(new HttpTimeoutException("No HTTP response data for " + timeout.toMillis()
                    + " ms; received " + bytesReceived + " bytes"));
            } finally {
                subscription.cancel();
            }
        }
    }

    synchronized void abort() {
        aborted = true;
        if (subscription != null && !complete) {
            try {
                onError(new InterruptedIOException("HTTP response interrupted"));
            } finally {
                subscription.cancel();
            }
        }
    }

    private void finish() {
        complete = true;
        if (alarm != null) {
            alarm.cancel(false);
        }
    }
}
