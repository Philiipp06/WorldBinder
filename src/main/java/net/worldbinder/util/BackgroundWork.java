package net.worldbinder.util;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Shared low-priority workers for export, validation and archive work. One core stays free for the game, and only a
 * small number of results waits in memory at any time.
 */
public final class BackgroundWork {
    private static final int THREADS = Math.max(1, Math.min(8, Runtime.getRuntime().availableProcessors() - 1));
    private static final ThreadLocal<Boolean> WORKER = ThreadLocal.withInitial(() -> false);
    private static final ExecutorService POOL;

    static {
        var number = new AtomicInteger();
        var pool = new ThreadPoolExecutor(THREADS, THREADS, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), task -> {
            Thread thread = new Thread(() -> { WORKER.set(true); task.run(); }, "WorldBinder Worker " + number.incrementAndGet());
            thread.setDaemon(true); thread.setPriority(Thread.MIN_PRIORITY);
            return thread;
        });
        pool.allowCoreThreadTimeOut(true);
        POOL = pool;
    }

    public interface Task<T, R> { R run(T value) throws IOException; }
    public interface Result<R> { void accept(R value) throws IOException; }

    private BackgroundWork() {}

    public static int threads() { return THREADS; }

    /**
     * Runs {@code task} for every item in parallel and hands the results to {@code result} on the calling thread in
     * the original order. The first failure stops further items and is thrown here.
     */
    public static <T, R> void ordered(Iterable<T> items, Task<? super T, ? extends R> task, Result<? super R> result) throws IOException {
        // Work started from a worker runs inline: waiting there for the same pool could block every thread.
        if (THREADS == 1 || WORKER.get()) { for (T item : items) result.accept(task.run(item)); return; }
        var running = new ArrayDeque<Future<? extends R>>();
        int window = THREADS * 3;
        try {
            for (Iterator<T> iterator = items.iterator(); iterator.hasNext() || !running.isEmpty();) {
                while (iterator.hasNext() && running.size() < window) { T item = iterator.next(); running.add(POOL.submit(() -> task.run(item))); }
                result.accept(running.remove().get());
            }
        } catch (ExecutionException exception) {
            switch (exception.getCause()) {
                case IOException io -> throw io;
                case RuntimeException runtime -> throw runtime;
                case Error error -> throw error;
                default -> throw new IOException(exception.getCause());
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new java.io.InterruptedIOException();
        } finally {
            running.forEach(future -> future.cancel(false));
        }
    }
}
