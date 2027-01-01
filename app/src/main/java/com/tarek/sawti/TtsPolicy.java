package com.tarek.sawti;

/**
 * When Teko is allowed to speak.
 *
 * Default is written-only. Speech is reserved for emergencies, and the list is
 * explicit here in code — the model never decides per reply.
 */
final class TtsPolicy {

    enum Kind {
        /** Nothing urgent: written only. */
        NORMAL,
        /** A security risk the owner must act on now. */
        EMERGENCY_SECURITY,
        /** A decision needed within seconds. */
        EMERGENCY_DECISION,
        /** Something is blocking important work right now. */
        EMERGENCY_WORK_BLOCKER
    }

    /** The only kinds allowed to make sound. */
    static boolean maySpeak(Kind k) {
        return k == Kind.EMERGENCY_SECURITY
                || k == Kind.EMERGENCY_DECISION
                || k == Kind.EMERGENCY_WORK_BLOCKER;
    }

    private TtsPolicy() { }
}
