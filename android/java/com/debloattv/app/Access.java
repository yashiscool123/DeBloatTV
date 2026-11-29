package com.debloattv.app;

/** Process-wide holder so the screens share one ADB/root session instead of re-authenticating. */
public final class Access {

    public static Shell shell;

    private static long lastFailure;
    private static final long RETRY_AFTER_MS = 60000;

    private Access() {
    }

    public static Shell get(android.content.Context context, Adb.Log log) {
        return get(context, log, false);
    }

    /**
     * @param force probe even if the last attempt failed recently (user pressed Run)
     */
    public static Shell get(android.content.Context context, Adb.Log log, boolean force) {
        if (shell != null && shell.available()) {
            return shell;
        }
        if (!force && shell != null && System.currentTimeMillis() - lastFailure < RETRY_AFTER_MS) {
            return shell;
        }
        // force means the user pressed Reconnect/Run: forget the remembered refusal and probe again.
        shell = Shell.open(context, log, 5555, force);
        if (!shell.available()) {
            lastFailure = System.currentTimeMillis();
        }
        return shell;
    }
}
