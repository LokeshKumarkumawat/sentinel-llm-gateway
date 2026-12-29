package com.bytebyteboot.sentinel.provider;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/** Closes a provider stream that stays silent for too long. Java has no read timeout for this kind of stream. */
public class StallGuard extends FilterInputStream {

    private static final ScheduledExecutorService CLOCK =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("stall-guard").factory());

    private final long limitNanos;
    private final ScheduledFuture<?> check;
    private volatile long waitingSince;             // 0 = we are not waiting for the provider right now
    private volatile boolean stalled;

    public StallGuard(InputStream in, Duration limit) {
        super(in);
        this.limitNanos = limit.toNanos();
        long period = Math.max(50, limit.toMillis() / 10);
        this.check = CLOCK.scheduleAtFixedRate(this::closeIfSilent, period, period, TimeUnit.MILLISECONDS);
    }

    @Override
    public int read() throws IOException {
        byte[] one = new byte[1];
        return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
    }

    @Override
    public int read(byte[] target, int offset, int length) throws IOException {
        // We measure only the time inside read(). A slow app is not the provider's fault.
        waitingSince = System.nanoTime() | 1;
        int count;
        try {
            count = super.read(target, offset, length);
        } catch (IOException e) {
            throw stalled ? new IOException("The provider was silent for too long", e) : e;
        } finally {
            waitingSince = 0;
        }
        if (stalled) {
            throw new IOException("The provider was silent for too long");
        }
        return count;
    }

    private void closeIfSilent() {
        long since = waitingSince;
        if (since != 0 && System.nanoTime() - since > limitNanos) {
            stalled = true;
            check.cancel(false);
            try {
                in.close();                         // wakes up the thread that waits in read()
            } catch (IOException e) {
                // nothing more we can do
            }
        }
    }

    @Override
    public void close() throws IOException {
        check.cancel(false);
        super.close();
    }
}
