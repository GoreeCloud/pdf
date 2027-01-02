package com.goreecloud.pdf.worker;

import com.goreecloud.pdf.engine.PdfBoxEngine;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.HashSet;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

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
    private static final int MAX_LISTED = 5_000;
    private final Sandbox sandbox;

    public PdfWorker() { this(new Sandbox()); }
    PdfWorker(Sandbox sandbox) { this.sandbox = sandbox; }

    /** Turn one 1-based page clockwise by 90, 180 or 270 degrees. */
    public PdfBoxEngine.Derivative rotate(byte[] input, int page, int degrees,
            Duration deadline, BooleanSupplier cancelled) throws IOException {
        if (page < 1 || page > PdfBoxEngine.MAX_PAGES
                || (degrees != 90 && degrees != 180 && degrees != 270))
            throw new Failure(Reason.REJECTED);
        return derivatives(List.of("rotate", Integer.toString(page), Integer.toString(degrees)),
                input, 1, deadline, cancelled).get(0);
    }

    /** Copy the given 1-based pages into a new document, in the given order. Also reorders and removes. */
    public PdfBoxEngine.Derivative extract(byte[] input, List<Integer> pages,
            Duration deadline, BooleanSupplier cancelled) throws IOException {
        return split(input, List.of(pages), deadline, cancelled).get(0);
    }

    /** Make one new document for each list of 1-based pages. */
    public List<PdfBoxEngine.Derivative> split(byte[] input, List<List<Integer>> parts,
            Duration deadline, BooleanSupplier cancelled) throws IOException {
        if (parts.isEmpty() || parts.size() > PdfBoxEngine.MAX_PAGES) throw new Failure(Reason.REJECTED);
        var arguments = new ArrayList<String>(List.of("split"));
        int listed = 0;
        for (List<Integer> part : parts) {
            listed += part.size();
            if (part.isEmpty() || listed > MAX_LISTED || new HashSet<>(part).size() != part.size()
                    || part.stream().anyMatch(page -> page < 1 || page > PdfBoxEngine.MAX_PAGES))
                throw new Failure(Reason.REJECTED);
            arguments.add(part.stream().map(String::valueOf).collect(Collectors.joining(",")));
        }
        var results = derivatives(arguments, input, parts.size(), deadline, cancelled);
        if (results.size() != parts.size()) throw new Failure(Reason.WORKER_FAILED);
        return results;
    }

    /** Make one new document for every group of so many pages. The last one may be shorter. */
    public List<PdfBoxEngine.Derivative> splitEvery(byte[] input, int pagesPerPart,
            Duration deadline, BooleanSupplier cancelled) throws IOException {
        if (pagesPerPart < 1 || pagesPerPart > PdfBoxEngine.MAX_PAGES) throw new Failure(Reason.REJECTED);
        return derivatives(List.of("split-every", Integer.toString(pagesPerPart)),
                input, PdfBoxEngine.MAX_PAGES, deadline, cancelled);
    }

    /** Join whole documents in the given order. Together they may be as large as one input. */
    public PdfBoxEngine.Merged merge(List<byte[]> inputs,
            Duration deadline, BooleanSupplier cancelled) throws IOException {
        if (inputs.size() < 2 || inputs.size() > PdfBoxEngine.MAX_MERGE) throw new Failure(Reason.REJECTED);
        var sources = new ArrayList<byte[]>();
        for (byte[] input : inputs) sources.add(checked(input));
        byte[] result = work(List.of("merge"), sources, 1, deadline, cancelled).get(0);
        return new PdfBoxEngine.Merged(sources.stream().map(PdfWorker::digest).toList(), digest(result), result);
    }

    private List<PdfBoxEngine.Derivative> derivatives(List<String> arguments, byte[] input, int most,
            Duration deadline, BooleanSupplier cancelled) throws IOException {
        byte[] source = checked(input);
        String original = digest(source);
        return work(arguments, List.of(source), most, deadline, cancelled).stream()
                .map(result -> new PdfBoxEngine.Derivative(original, digest(result), result)).toList();
    }

    private List<byte[]> work(List<String> arguments, List<byte[]> sources, int most,
            Duration deadline, BooleanSupplier cancelled) throws IOException {
        Objects.requireNonNull(cancelled);
        if (deadline == null || deadline.isNegative() || deadline.isZero()
                || deadline.compareTo(MAX_DEADLINE) > 0)
            throw new IllegalArgumentException("Deadline outside supported range");
        if (sources.stream().mapToLong(source -> source.length).sum() > PdfBoxEngine.MAX_INPUT_BYTES)
            throw new Failure(Reason.REJECTED);
        var sent = new ByteArrayOutputStream();
        Frames.write(sent, sources);
        var result = sandbox.run(PdfWorkerMain.class, arguments, sent.toByteArray(),
                PdfBoxEngine.MAX_OUTPUT_BYTES + Frames.overhead(most), deadline, cancelled);
        switch (result.exit()) {
            case 0 -> { }
            case Sandbox.EXIT_REJECTED -> throw new Failure(Reason.REJECTED);
            case Sandbox.EXIT_RESOURCE, KILLED, CPU_TIME_USED_UP ->
                throw new Failure(Reason.RESOURCE_LIMIT);
            default -> throw new Failure(Reason.WORKER_FAILED);
        }
        List<byte[]> results;
        try { results = Frames.read(result.output(), most); }
        catch (IOException e) { throw new Failure(Reason.WORKER_FAILED); }
        for (byte[] each : results) if (!hasHeader(each)) throw new Failure(Reason.WORKER_FAILED);
        return results;
    }

    private static byte[] checked(byte[] input) throws Failure {
        if (input == null || input.length < 5 || input.length > PdfBoxEngine.MAX_INPUT_BYTES)
            throw new Failure(Reason.REJECTED);
        byte[] source = input.clone();
        if (!hasHeader(source)) throw new Failure(Reason.REJECTED);
        return source;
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
