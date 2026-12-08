package com.publicissapient.triage.notification.channel;

/**
 * Per-thread count of the transport attempts made by the current delivery. A notifier that retries calls
 * {@link #record()} on every attempt, because the retries are invisible to the caller of {@link Notifier#send}.
 */
public final class DeliveryAttempts {

    private static final ThreadLocal<Integer> COUNT = new ThreadLocal<>();

    private DeliveryAttempts() {
    }

    public static void record() {
        var count = COUNT.get();
        COUNT.set(count == null ? 1 : count + 1);
    }

    /** Returns the attempts recorded on this thread since the previous call and starts again at zero. */
    public static int takeCount() {
        var count = COUNT.get();
        COUNT.remove();
        return count == null ? 0 : count;
    }
}
