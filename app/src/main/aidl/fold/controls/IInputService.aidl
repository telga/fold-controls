package fold.controls;

import fold.controls.IStatusListener;

/**
 * Runs as the shell user inside Shizuku. Every method is a fixed, narrow operation: there is no
 * generic command endpoint (IN-07). Status codes are InputService.OK / STALE / BLOCKED / FOCUS_LOST / DEVICE.
 */
interface IInputService {
    /** "taskId package" of the topmost task not owned by an excluded package, or "" when none. */
    String findTarget(in String[] excludedPackages) = 1;
    /** Puts the target task in the upper split and the control task below. "ok"/"error ..." plus bounds. */
    String split(int targetTask, int controlTask) = 2;
    /** Leaves split-screen with the target fullscreen. "ok" or "error ...". */
    String unsplit(int targetTask) = 3;
    String focusedPackage() = 4;
    /** Starts accepting commands for this epoch once the target holds input focus. */
    int arm(long epoch, String targetPackage, IStatusListener listener) = 5;
    /** Flat [kind, a, b] command triples, see fold.core.Wire. */
    int submit(long epoch, in int[] commands) = 6;
    void releaseAll() = 7;
    void disarm() = 8;
    void destroy() = 16777114;
}
