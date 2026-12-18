package com.mayezer.streaminghistory.history;

public class HistoryProblem extends RuntimeException {
    private final int status;

    public HistoryProblem(int status, String message) {
        super(message);
        this.status = status;
    }

    public int status() { return status; }
}
