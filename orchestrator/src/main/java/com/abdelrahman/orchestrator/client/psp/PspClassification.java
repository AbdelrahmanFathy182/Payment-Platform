package com.abdelrahman.orchestrator.client.psp;

/**
 * How the orchestrator should react to one PSP call. The classification is
 * derived only from observable HTTP facts, never from the simulator's mode.
 */
public enum PspClassification {

    /** The PSP confirmed the state this call was trying to reach. */
    CONFIRMED,

    /** The payment was declined. Terminal; do not retry. */
    DECLINED,

    /** The PSP accepted the operation but has not finished it yet. */
    PENDING,

    /** The call had no effect and may be retried with the same key. */
    TRANSIENT,

    /** The operation may have committed; resolve by querying the same key. */
    IN_DOUBT,

    /** The call cannot succeed as sent; needs attention, do not retry blindly. */
    HARD_ERROR,

    /** The response contradicts the request or the PSP contract. */
    BUG
}
