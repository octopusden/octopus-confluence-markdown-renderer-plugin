package org.octopusden.octopus.cdt.mdrenderer;

import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Runs a task on a thread with a small stack, so that the tests of a stack overflow do not depend on the -Xss of the JVM
 * (a large one makes a deep recursion succeed, and the test fail).
 */
public final class SmallStack {
    private static final long STACK_BYTES = 512L * 1024;

    private SmallStack() {
    }

    public static <T> T call(Callable<T> task) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread thread = new Thread(null, () -> {
            try {
                result.set(task.call());
            } catch (Throwable e) {
                failure.set(e);
            }
        }, "small-stack", STACK_BYTES);
        thread.start();
        thread.join();
        if (failure.get() instanceof Exception) {
            throw (Exception) failure.get();
        }
        if (failure.get() != null) {
            throw new AssertionError("failed on the small stack", failure.get());
        }
        return result.get();
    }
}
