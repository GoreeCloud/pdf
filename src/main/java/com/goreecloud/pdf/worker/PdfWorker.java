package com.goreecloud.pdf.worker;

import com.goreecloud.pdf.engine.PdfBoxEngine;
import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import org.apache.commons.logging.LogFactory;
import org.apache.fontbox.ttf.TTFParser;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.RandomAccessRead;

/**
 * Linux/POSIX controlled-input subprocess boundary. Not an OS security sandbox.
 * The caller supplies a trusted scratch root; no document-supplied paths or commands.
 */
public final class PdfWorker {
    public enum Reason { CANCELLED, DEADLINE, REJECTED, WORKER_FAILED, IO_FAILURE }
    public static final class Failure extends IOException {
        private final Reason reason;
        private Failure(Reason reason) { super(reason.name()); this.reason = reason; }
        public Reason reason() { return reason; }
    }
    private static final Duration MAX_DEADLINE = Duration.ofSeconds(60);
    private static final String PRIVATE = "rwx------";
    private final Path scratchRoot;
    public PdfWorker(Path scratchRoot) {
        this.scratchRoot = Objects.requireNonNull(scratchRoot).toAbsolutePath().normalize();
    }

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
        long started = System.nanoTime(), budget = deadline.toNanos();
        check(started, budget, cancelled);
        if (!Files.isDirectory(scratchRoot, LinkOption.NOFOLLOW_LINKS)
                || !Files.getFileStore(scratchRoot).supportsFileAttributeView("posix"))
            throw new Failure(Reason.IO_FAILURE);

        Path scratch = null;
        Process child = null;
        boolean interrupted = false;
        try {
            scratch = Files.createTempDirectory(scratchRoot, "pdf-job-",
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString(PRIVATE)));
            Files.write(scratch.resolve("input.pdf"), source, StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE);
            check(started, budget, cancelled);
            var command = new ProcessBuilder(
                    Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-Xmx192m", "-XX:ActiveProcessorCount=2", "-Djava.awt.headless=true",
                    "-Djava.io.tmpdir=" + scratch, "-Duser.home=" + scratch,
                    "-Dpdfbox.fontcache=" + scratch, "-cp", classPath(),
                    PdfWorkerMain.class.getName(), Integer.toString(page), Integer.toString(degrees));
            command.directory(scratch.toFile());
            command.environment().clear();
            command.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            command.redirectError(ProcessBuilder.Redirect.DISCARD);
            child = command.start();
            child.getOutputStream().close();
            while (!child.waitFor(20, TimeUnit.MILLISECONDS)) {
                check(started, budget, cancelled);
            }
            check(started, budget, cancelled);
            if (child.exitValue() == 2) throw new Failure(Reason.REJECTED);
            if (child.exitValue() != 0) throw new Failure(Reason.WORKER_FAILED);
            Path output = scratch.resolve("output.pdf");
            if (!Files.isRegularFile(output, LinkOption.NOFOLLOW_LINKS))
                throw new Failure(Reason.WORKER_FAILED);
            byte[] bytes;
            try (var stream = Files.newInputStream(output, LinkOption.NOFOLLOW_LINKS)) {
                bytes = stream.readNBytes(PdfBoxEngine.MAX_OUTPUT_BYTES + 1);
            }
            if (bytes.length > PdfBoxEngine.MAX_OUTPUT_BYTES || !hasHeader(bytes))
                throw new Failure(Reason.WORKER_FAILED);
            check(started, budget, cancelled);
            return new PdfBoxEngine.Derivative(digest(source), digest(bytes), bytes);
        } catch (InterruptedException e) {
            interrupted = true;
            throw new Failure(Reason.CANCELLED);
        } catch (Failure e) {
            throw e;
        } catch (IOException e) {
            throw new Failure(Reason.IO_FAILURE);
        } finally {
            try {
                if (child != null && child.isAlive()) {
                    child.destroyForcibly();
                    // Interruption is restored after the bounded termination attempt.
                    long stop = System.nanoTime();
                    while (child.isAlive() && System.nanoTime() - stop < TimeUnit.SECONDS.toNanos(5)) {
                        try { child.waitFor(25, TimeUnit.MILLISECONDS); }
                        catch (InterruptedException e) { interrupted = true; }
                    }
                    if (child.isAlive()) throw new Failure(Reason.WORKER_FAILED);
                }
                if (scratch != null) {
                    try (var paths = Files.walk(scratch)) {
                        for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList())
                            Files.delete(path);
                    }
                }
            } finally {
                if (interrupted) Thread.currentThread().interrupt();
            }
        }
    }

    private static void check(long started, long budget, BooleanSupplier cancelled) throws Failure {
        if (Thread.currentThread().isInterrupted() || cancelled.getAsBoolean())
            throw new Failure(Reason.CANCELLED);
        if (System.nanoTime() - started >= budget) throw new Failure(Reason.DEADLINE);
    }
    private static boolean hasHeader(byte[] data) {
        return data.length >= 5 && data[0]=='%' && data[1]=='P' && data[2]=='D'
                && data[3]=='F' && data[4]=='-';
    }
    private static String digest(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private static String classPath() throws IOException {
        try {
            var paths = new java.util.LinkedHashSet<String>();
            for (Class<?> type : Arrays.asList(PdfWorkerMain.class, PdfBoxEngine.class, Loader.class,
                    RandomAccessRead.class, TTFParser.class, LogFactory.class)) {
                Path path = Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
                paths.add(path.toAbsolutePath().normalize().toString());
            }
            return paths.stream().collect(Collectors.joining(File.pathSeparator));
        } catch (URISyntaxException | RuntimeException e) {
            throw new IOException("Worker classpath unavailable");
        }
    }
}
