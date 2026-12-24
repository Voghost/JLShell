package com.jlshell.app;

import com.jlshell.core.support.PerformanceTrace;

/** One launch, spanning launcher, Swing toolkit and workbench initialization. */
final class StartupTiming {
    private static final PerformanceTrace TRACE = PerformanceTrace.start("startup", "desktop");
    static PerformanceTrace trace() { return TRACE; }

    private StartupTiming() {}
}
