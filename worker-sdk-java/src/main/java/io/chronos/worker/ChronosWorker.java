package io.chronos.worker;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Bounded polling worker with automatic lease heartbeats and graceful or crash-simulated shutdown.
 */
public class ChronosWorker implements AutoCloseable {

    private final String workerId;
    private final ChronosWorkerClient client;
    private final Map<String, ActivityHandler> handlers = new ConcurrentHashMap<>();
    private final int maxConcurrency;
    private final long pollIntervalMs;
    private final long heartbeatIntervalMs;
    private final Semaphore permits;
    private final ExecutorService taskPool;
    private final ScheduledExecutorService schedulerPool;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private Thread pollThread;

    public ChronosWorker(
            String workerId,
            ChronosWorkerClient client,
            int maxConcurrency,
            long pollIntervalMs,
            long heartbeatIntervalMs
    ) {
        this.workerId = workerId;
        this.client = client;
        this.maxConcurrency = Math.max(1, maxConcurrency);
        this.pollIntervalMs = Math.max(25L, pollIntervalMs);
        this.heartbeatIntervalMs = Math.max(100L, heartbeatIntervalMs);
        this.permits = new Semaphore(this.maxConcurrency);
        this.taskPool = Executors.newFixedThreadPool(this.maxConcurrency, r -> {
            Thread t = new Thread(r, "chronos-task-" + workerId);
            t.setDaemon(true);
            return t;
        });
        this.schedulerPool = Executors.newScheduledThreadPool(1, r -> {
            Thread t = new Thread(r, "chronos-hb-" + workerId);
            t.setDaemon(true);
            return t;
        });
    }

    public ChronosWorker register(String activityType, ActivityHandler handler) {
        handlers.put(activityType, handler);
        return this;
    }

    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        pollThread = new Thread(this::pollLoop, "chronos-worker-" + workerId);
        pollThread.setDaemon(true);
        pollThread.start();
    }

    private void pollLoop() {
        List<String> types = List.copyOf(handlers.keySet());
        while (running.get() && !Thread.currentThread().isInterrupted()) {
            try {
                int available = permits.availablePermits();
                if (available > 0 && !types.isEmpty()) {
                    List<TaskContext> tasks = client.claim(workerId, types, Math.min(available, maxConcurrency));
                    for (TaskContext task : tasks) {
                        if (permits.tryAcquire()) {
                            taskPool.submit(() -> executeTask(task));
                        }
                    }
                    if (!tasks.isEmpty()) {
                        continue;
                    }
                }
                Thread.sleep(pollIntervalMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception ignored) {
                try {
                    Thread.sleep(pollIntervalMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
    }

    private void executeTask(TaskContext task) {
        ScheduledFuture<?> hbFuture = schedulerPool.scheduleAtFixedRate(() -> {
            if (!running.get()) {
                return;
            }
            try {
                client.heartbeat(task.stepId(), task.fence());
            } catch (Exception ignored) {
            }
        }, heartbeatIntervalMs, heartbeatIntervalMs, TimeUnit.MILLISECONDS);

        try {
            ActivityHandler handler = handlers.get(task.nodeType());
            if (handler == null) {
                client.fail(task.stepId(), task.fence(), "MISSING_HANDLER", false);
                return;
            }
            Map<String, Object> result = handler.execute(task);
            if (running.get()) {
                client.complete(task.stepId(), task.fence(), result);
            }
        } catch (ActivityFailureException ex) {
            if (running.get()) {
                try {
                    client.fail(task.stepId(), task.fence(), ex.getErrorCode(), ex.isRetryable());
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ex) {
            if (running.get()) {
                try {
                    client.fail(task.stepId(), task.fence(), "UNHANDLED_ERROR", true);
                } catch (Exception ignored) {
                }
            }
        } finally {
            hbFuture.cancel(false);
            permits.release();
        }
    }

    /**
     * Graceful shutdown: stops polling and waits for in-flight tasks.
     */
    public void shutdown(long timeoutMs) {
        running.set(false);
        if (pollThread != null) {
            pollThread.interrupt();
        }
        taskPool.shutdown();
        schedulerPool.shutdownNow();
        try {
            taskPool.awaitTermination(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Simulates an abrupt worker crash without completing/acking in-flight tasks.
     */
    public void stopNow() {
        running.set(false);
        if (pollThread != null) {
            pollThread.interrupt();
        }
        schedulerPool.shutdownNow();
        taskPool.shutdownNow();
    }

    @Override
    public void close() {
        shutdown(5_000L);
    }
}
