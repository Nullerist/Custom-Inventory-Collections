package dev.nullerist.invcoll.core;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Pure-Java client-side state machine for correlated {@code C2SConfigMutationPayload} transactions.
 * Enforces single in-flight mutation, strict requestId/opCode matching, ordered multi-step execution
 * ({@code CREATE/UPDATE -> REORDER(xN) -> BATCH_CAPS}), authoritative sync generation wait,
 * timeout recovery, and disconnect cancellation.
 */
public final class ConfigMutationClientState {
    public static final long SAVE_TIMEOUT_MS = 8_000L;
    public static final int MAX_REORDER_STEPS = 16;

    // Mirrors C2SConfigMutationPayload op codes (kept pure-Java with zero MC imports)
    public static final int OP_CREATE_CATEGORY = 1;
    public static final int OP_UPDATE_CATEGORY = 2;
    public static final int OP_DELETE_OR_RESET = 3;
    public static final int OP_REORDER = 4;
    public static final int OP_BATCH_SET_VARIANT_CAPS = 6;

    public enum StepKind {
        CREATE_OR_UPDATE,
        REORDER,
        BATCH_CAPS,
        DELETE_OR_RESET
    }

    public enum AckAction {
        IGNORED,
        FAILED,
        SEND_NEXT_REORDER,
        SEND_BATCH_CAPS,
        WAIT_SYNC,
        COMPLETE_CLOSE
    }

    public record AckDecision(
            AckAction action,
            int nextRequestId,
            String resolvedCategoryId,
            int reorderDirection,
            boolean completedStepWasReorder,
            boolean upsertJustCommitted,
            String messageKey,
            List<String> messageArgs
    ) {
        public static AckDecision ignored() {
            return new AckDecision(AckAction.IGNORED, 0, "", 0, false, false, "", Collections.emptyList());
        }
    }

    public enum TickDecision {
        NONE,
        COMPLETE_CLOSE,
        TIMED_OUT,
        DISCONNECTED
    }

    private static final AtomicInteger NEXT_REQUEST_ID = new AtomicInteger(1);

    private boolean inFlight = false;
    private int activeRequestId = 0;
    private int activeOpCode = 0;
    private StepKind activeStepKind = null;
    private long lastSentAtMs = 0L;
    private int waitingForSyncGen = 0;
    private String resolvedCategoryId = "";
    private int remainingReorderSteps = 0;
    private int reorderDir = 0;
    private boolean hasPendingBatchCaps = false;
    private boolean upsertCommitted = false;

    public static int nextRequestId() {
        while (true) {
            int cur = NEXT_REQUEST_ID.get();
            int next = (cur == Integer.MAX_VALUE || cur <= 0) ? 1 : cur + 1;
            if (NEXT_REQUEST_ID.compareAndSet(cur, next)) {
                return cur <= 0 ? 1 : cur;
            }
        }
    }

    public boolean isInFlight() {
        return inFlight;
    }

    public int getActiveRequestId() {
        return activeRequestId;
    }

    public int getActiveOpCode() {
        return activeOpCode;
    }

    public String getResolvedCategoryId() {
        return resolvedCategoryId;
    }

    public boolean isUpsertCommitted() {
        return upsertCommitted;
    }

    public int getWaitingForSyncGen() {
        return waitingForSyncGen;
    }

    public int beginSave(boolean createMode, String initialId, int pendingOrderDelta, boolean hasPendingBatchCaps, long nowMs) {
        if (inFlight) return -1;
        int reqId = nextRequestId();
        this.inFlight = true;
        this.activeRequestId = reqId;
        this.activeOpCode = createMode ? OP_CREATE_CATEGORY : OP_UPDATE_CATEGORY;
        this.activeStepKind = StepKind.CREATE_OR_UPDATE;
        this.lastSentAtMs = nowMs;
        this.waitingForSyncGen = 0;
        this.resolvedCategoryId = initialId == null ? "" : initialId;
        this.remainingReorderSteps = createMode ? 0 : Math.min(Math.abs(pendingOrderDelta), MAX_REORDER_STEPS);
        this.reorderDir = pendingOrderDelta < 0 ? -1 : (pendingOrderDelta > 0 ? 1 : 0);
        this.hasPendingBatchCaps = hasPendingBatchCaps;
        this.upsertCommitted = false;
        return reqId;
    }

    public int beginDelete(String categoryId, long nowMs) {
        if (inFlight) return -1;
        int reqId = nextRequestId();
        this.inFlight = true;
        this.activeRequestId = reqId;
        this.activeOpCode = OP_DELETE_OR_RESET;
        this.activeStepKind = StepKind.DELETE_OR_RESET;
        this.lastSentAtMs = nowMs;
        this.waitingForSyncGen = 0;
        this.resolvedCategoryId = categoryId == null ? "" : categoryId;
        this.remainingReorderSteps = 0;
        this.reorderDir = 0;
        this.hasPendingBatchCaps = false;
        this.upsertCommitted = false;
        return reqId;
    }

    public AckDecision onAck(
            int requestId,
            int opCode,
            boolean ok,
            String resolvedCatId,
            String msgKey,
            List<String> msgArgs,
            int ackSyncGen,
            int clientCompletedGen,
            long nowMs
    ) {
        if (!inFlight || requestId <= 0 || requestId != activeRequestId || opCode != activeOpCode) {
            return AckDecision.ignored();
        }
        String safeKey = msgKey == null ? "" : msgKey;
        List<String> safeArgs = msgArgs == null ? Collections.emptyList() : msgArgs;

        if (!ok) {
            clear();
            return new AckDecision(AckAction.FAILED, 0, resolvedCategoryId, 0, false, false, safeKey, safeArgs);
        }

        StepKind finishedStep = this.activeStepKind;
        boolean upsertNow = false;
        boolean reorderNow = false;

        if (finishedStep == StepKind.CREATE_OR_UPDATE) {
            this.upsertCommitted = true;
            upsertNow = true;
            if (resolvedCatId != null && !resolvedCatId.isEmpty()) {
                this.resolvedCategoryId = resolvedCatId;
            }
        } else if (finishedStep == StepKind.REORDER) {
            reorderNow = true;
            if (this.remainingReorderSteps > 0) this.remainingReorderSteps--;
        } else if (finishedStep == StepKind.BATCH_CAPS) {
            this.hasPendingBatchCaps = false;
        } else if (finishedStep == StepKind.DELETE_OR_RESET) {
            if (resolvedCatId != null && !resolvedCatId.isEmpty()) {
                this.resolvedCategoryId = resolvedCatId;
            }
        }

        if (this.remainingReorderSteps > 0 && this.reorderDir != 0) {
            int nextReqId = nextRequestId();
            this.activeRequestId = nextReqId;
            this.activeOpCode = OP_REORDER;
            this.activeStepKind = StepKind.REORDER;
            this.lastSentAtMs = nowMs;
            return new AckDecision(AckAction.SEND_NEXT_REORDER, nextReqId, this.resolvedCategoryId, this.reorderDir, reorderNow, upsertNow, safeKey, safeArgs);
        }

        if (this.hasPendingBatchCaps) {
            int nextReqId = nextRequestId();
            this.activeRequestId = nextReqId;
            this.activeOpCode = OP_BATCH_SET_VARIANT_CAPS;
            this.activeStepKind = StepKind.BATCH_CAPS;
            this.lastSentAtMs = nowMs;
            return new AckDecision(AckAction.SEND_BATCH_CAPS, nextReqId, this.resolvedCategoryId, 0, reorderNow, upsertNow, safeKey, safeArgs);
        }

        if (ackSyncGen <= 0 || clientCompletedGen >= ackSyncGen) {
            String doneId = this.resolvedCategoryId;
            clear();
            return new AckDecision(AckAction.COMPLETE_CLOSE, 0, doneId, 0, reorderNow, upsertNow, safeKey, safeArgs);
        }

        this.waitingForSyncGen = ackSyncGen;
        this.activeRequestId = 0;
        this.activeOpCode = 0;
        this.lastSentAtMs = nowMs;
        return new AckDecision(AckAction.WAIT_SYNC, 0, this.resolvedCategoryId, 0, reorderNow, upsertNow, safeKey, safeArgs);
    }

    public TickDecision onTick(int clientCompletedGen, boolean connected, long nowMs) {
        if (!inFlight) return TickDecision.NONE;
        if (!connected) {
            clear();
            return TickDecision.DISCONNECTED;
        }
        if (waitingForSyncGen > 0 && clientCompletedGen >= waitingForSyncGen) {
            clear();
            return TickDecision.COMPLETE_CLOSE;
        }
        if (nowMs - lastSentAtMs > SAVE_TIMEOUT_MS) {
            clear();
            return TickDecision.TIMED_OUT;
        }
        return TickDecision.NONE;
    }

    public void cancel() {
        clear();
    }

    private void clear() {
        this.inFlight = false;
        this.activeRequestId = 0;
        this.activeOpCode = 0;
        this.activeStepKind = null;
        this.waitingForSyncGen = 0;
        this.remainingReorderSteps = 0;
        this.reorderDir = 0;
        this.hasPendingBatchCaps = false;
    }
}
