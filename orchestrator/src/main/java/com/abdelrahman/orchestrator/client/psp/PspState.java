package com.abdelrahman.orchestrator.client.psp;

/** Payment states the PSP can report. */
public enum PspState {
    PENDING,
    AUTHORIZED,
    DECLINED,
    CAPTURED,
    VOIDED
}
