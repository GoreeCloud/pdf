package com.goreecloud.pdf.worker;

import com.goreecloud.pdf.engine.PdfBoxEngine;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/**
 * Runs PDF operations in a separate process inside a fail-closed Linux {@link Sandbox}.
 * The calling process never parses the document. Call it from a platform thread.
 */
public final class PdfWorker {
    /**
     * SANDBOX_UNAVAILABLE means that the host lacks a required protection, and that the document
     * was not opened. RESOURCE_LIMIT means that the job was ended for using too much.
     */
    public enum Reason {
        CANCELLED, DEADLINE, REJECTED, RESOURCE_LIMIT, WORKER_FAILED, SANDBOX_UNAVAILABLE, IO_FAILURE
    }
    public static final class Failure extends IOException {
        private final Reason reason;
        Failure(Reason reason) { super(reason.name()); this.reason = reason; }
        public Reason reason() { return reason; }
    }
    static final Duration MAX_DEADLINE = Duration.ofSeconds(60);
    private static final int KILLED = 128 + 9, CPU_TIME_USED_UP = 128 + 24;
    private final Sandbox sandbox;

    public PdfWorker() { this(new Sandbox()); }
    PdfWorker(Sandbox sandbox) { this.sandbox = sandbox; }

    public PdfBoxEngine.Derivative rotate(byte[] input, int page, int degrees,
            Duration deadline, BooleanSupplier cancelled) throws IOException {
        Objects.requireNonNull(cancelled);
        if (deadline == null || deadline.isNegative() || deadline.isZero()
                || deadline.compareTo(MAX_DEADLINE) > 0)
            throw new IllegalArgumentException("Deadline outside supported range");
        if (input == null || input.length < 5 || input.length > PdfBoxEngine.MAX_INPUT_BYTES
                || page < 1 || page > PdfBoxEngine.MAX_PAGES
                || (degrees != 90 && degrees != 180 && degrees != 270))
            throw new Failure(Reason.REJECTED);
        byte[] source = input.clone();
        if (!hasHeader(source)) throw new Failure(Reason.REJECTED);
        var result = sandbox.run(PdfWorkerMain.class,
                List.of(Integer.toString(page), Integer.toString(degrees)),
                source, PdfBoxEngine.MAX_OUTPUT_BYTES, deadline, cancelled);
        switch (result.exit()) {
            case 0 -> { }
            case Sandbox.EXIT_REJECTED -> throw new Failure(Reason.REJECTED);
            case Sandbox.EXIT_RESOURCE, KILLED, CPU_TIME_USED_UP ->
                throw new Failure(Reason.RESOURCE_LIMIT);
            default -> throw new Failure(Reason.WORKER_FAILED);
        }
        if (!hasHeader(result.output())) throw new Failure(Reason.WORKER_FAILED);
        return new PdfBoxEngine.Derivative(digest(source), digest(result.output()), result.output());
    }

    private static boolean hasHeader(byte[] data) {
        return data.length >= 5 && data[0]=='%' && data[1]=='P' && data[2]=='D'
                && data[3]=='F' && data[4]=='-';
    }
    private static String digest(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
