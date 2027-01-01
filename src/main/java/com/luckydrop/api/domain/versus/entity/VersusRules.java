package com.luckydrop.api.domain.versus.entity;

public final class VersusRules {
    private VersusRules() {
    }

    public enum Mode { BALANCE, WORLD_CUP }
    public enum Status { READY, IN_PROGRESS, PAUSED, COMPLETED }
    public enum Phase { PENDING, OPEN, CLOSED, BYE, VOID }
    public enum Side { A, B }
    public enum Action { OPEN_LOBBY, CANCEL_LOBBY, START, CLOSE, NEXT, PAUSE, RESUME, COMPLETE }
}
