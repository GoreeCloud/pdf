package com.goreecloud.pdf.worker;

import com.goreecloud.pdf.engine.PdfBoxEngine;
import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.apache.commons.logging.LogFactory;
import org.apache.fontbox.ttf.TTFParser;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.RandomAccessRead;

/**
 * Runs one fixed Java entry point inside a Linux sandbox. There is no unsandboxed fallback:
 * if any layer is missing, the document is never handed over.
 *
 * <p>Layers: a control group (memory, swap, tasks, processor, run time), Bubblewrap namespaces
 * (user, process, network, IPC, host name, control group) with a read-only view that holds only
 * system libraries, the Java runtime and the worker's own classes, and per-process limits.
 * Documents travel through pipes, so no document is ever written to the host's disk.
 */
final class Sandbox {
    static final long MEMORY_BYTES = 640L << 20;
    static final long ADDRESS_SPACE_BYTES = 2L << 30;
    static final long TEMPORARY_BYTES = 32L << 20;
    static final int TASKS = 64;
    static final int OPEN_FILES = 256;
    static final int CPU_SECONDS = 120;
    static final int READY = 'R';
    static final int EXIT_REJECTED = 2, EXIT_RESOURCE = 3, EXIT_FAILED = 4, EXIT_NOT_ISOLATED = 5;
    private static final Path CGROUPS = Path.of("/sys/fs/cgroup");

    record Result(int exit, byte[] output) {}

    private final Path systemdRun, bubblewrap, prlimit;

    Sandbox() {
        this(Path.of("/usr/bin/systemd-run"), Path.of("/usr/bin/bwrap"), Path.of("/usr/bin/prlimit"));
    }

    Sandbox(Path systemdRun, Path bubblewrap, Path prlimit) {
        this.systemdRun = systemdRun;
        this.bubblewrap = bubblewrap;
        this.prlimit = prlimit;
    }

    /** Blocks until the sandbox and every process in it are gone. Use a platform thread. */
    Result run(Class<?> entry, List<String> arguments, byte[] input, int maxOutput,
            Duration deadline, BooleanSupplier cancelled) throws PdfWorker.Failure {
        // The kernel ends the sandbox when the thread that started it ends.
        if (Thread.currentThread().isVirtual())
            throw new IllegalStateException("The sandbox needs a platform thread");
        long started = System.nanoTime(), budget = deadline.toNanos();
        check(started, budget, cancelled);
        Process child = null;
        Path group = null;
        boolean interrupted = false;
        try {
            for (Path tool : List.of(systemdRun, bubblewrap, prlimit))
                if (!Files.isExecutable(tool)) throw unavailable();
            child = start(entry, arguments);
            var process = child;
            var ready = new CompletableFuture<Boolean>();
            var output = new CompletableFuture<byte[]>();
            Thread.ofPlatform().daemon().name("pdf-sandbox-output").start(() -> {
                try (var stream = process.getInputStream()) {
                    ready.complete(stream.read() == READY);
                    output.complete(stream.readNBytes(maxOutput + 1));
                } catch (IOException | RuntimeException | Error e) {
                    ready.complete(false);
                    output.completeExceptionally(e);
                }
            });
            if (!await(ready, started, budget, cancelled)) {
                await(child.onExit(), started, budget, cancelled);
                throw child.exitValue() == EXIT_RESOURCE
                        ? new PdfWorker.Failure(PdfWorker.Reason.RESOURCE_LIMIT) : unavailable();
            }
            group = limitedGroup(child.pid());
            Thread.ofPlatform().daemon().name("pdf-sandbox-input").start(() -> {
                // A worker that stops early closes the pipe; its exit value tells why.
                try (var stream = process.getOutputStream()) { stream.write(input); }
                catch (IOException ignored) { }
            });
            byte[] bytes = await(output, started, budget, cancelled);
            if (bytes.length > maxOutput) throw new PdfWorker.Failure(PdfWorker.Reason.WORKER_FAILED);
            await(child.onExit(), started, budget, cancelled);
            return new Result(child.exitValue(), bytes);
        } catch (InterruptedException e) {
            interrupted = true;
            throw new PdfWorker.Failure(PdfWorker.Reason.CANCELLED);
        } catch (PdfWorker.Failure e) {
            throw e;
        } catch (ExecutionException e) {
            throw new PdfWorker.Failure(PdfWorker.Reason.IO_FAILURE);
        } finally {
            try {
                if (child != null) interrupted |= stop(child, group);
            } finally {
                if (interrupted) Thread.currentThread().interrupt();
            }
        }
    }

    private Process start(Class<?> entry, List<String> arguments) throws PdfWorker.Failure {
        try {
            var builder = new ProcessBuilder(command(entry, arguments));
            builder.directory(new File("/"));
            builder.redirectError(ProcessBuilder.Redirect.DISCARD);
            builder.environment().clear();
            builder.environment().put("XDG_RUNTIME_DIR",
                    "/run/user/" + Files.getAttribute(Path.of("/proc/self"), "unix:uid"));
            return builder.start();
        } catch (IOException e) {
            throw unavailable();
        }
    }

    private List<String> command(Class<?> entry, List<String> arguments) throws IOException {
        var c = new ArrayList<String>();
        add(c, systemdRun, "--user", "--scope", "--quiet", "--collect",
                "--unit=goreecloud-pdf-" + UUID.randomUUID(),
                "--description=GoreeCloud PDF job",
                "--property=MemoryMax=" + MEMORY_BYTES, "--property=MemorySwapMax=0",
                "--property=OOMPolicy=kill", "--property=TasksMax=" + TASKS, "--property=CPUQuota=200%",
                "--property=RuntimeMaxSec=" + (PdfWorker.MAX_DEADLINE.toSeconds() + 5), "--");
        add(c, bubblewrap, "--unshare-user", "--unshare-pid", "--unshare-net", "--unshare-ipc",
                "--unshare-uts", "--unshare-cgroup", "--disable-userns", "--die-with-parent",
                "--new-session", "--cap-drop", "ALL", "--clearenv", "--hostname", "pdf");
        Path java = Path.of(System.getProperty("java.home")).toRealPath();
        for (String path : List.of("/usr/lib", "/usr/lib64"))
            add(c, "--ro-bind-try", path, path);
        add(c, "--symlink", "usr/lib", "/lib", "--symlink", "usr/lib64", "/lib64");
        for (Path path : List.of(prlimit, java)) add(c, "--ro-bind", path, path);
        for (Path path : linkedOutside(java)) add(c, "--ro-bind", path, path);
        var classes = new ArrayList<String>();
        for (Path source : classPath()) {
            String inside = "/app/" + classes.size();
            add(c, "--ro-bind", source, inside);
            classes.add(inside);
        }
        add(c, "--proc", "/proc", "--dev", "/dev", "--remount-ro", "/dev",
                "--perms", "0700", "--size", TEMPORARY_BYTES, "--tmpfs", "/tmp",
                "--remount-ro", "/", "--chdir", "/tmp", "--");
        add(c, prlimit, "--as=" + both(ADDRESS_SPACE_BYTES), "--cpu=" + both(CPU_SECONDS),
                "--fsize=" + both(TEMPORARY_BYTES), "--nofile=" + both(OPEN_FILES),
                "--nproc=" + both(TASKS), "--core=" + both(0));
        add(c, java.resolve("bin/java"), "-Xmx192m", "-Xss1m", "-XX:+UseSerialGC",
                "-XX:TieredStopAtLevel=1", "-XX:ActiveProcessorCount=2", "-XX:MaxMetaspaceSize=96m",
                "-XX:CompressedClassSpaceSize=32m", "-XX:ReservedCodeCacheSize=48m",
                "-XX:MaxDirectMemorySize=16m", "-XX:-UsePerfData", "-XX:+DisableAttachMechanism",
                "-XX:+ExitOnOutOfMemoryError",
                // Java prints its own warnings to standard output, which carries the result here.
                "-Xlog:disable", "-XX:+DisplayVMOutputToStderr", "-Djava.awt.headless=true", "-Djava.io.tmpdir=/tmp",
                "-Duser.home=/tmp", "-Dpdfbox.fontcache=/tmp",
                "-cp", String.join(File.pathSeparator, classes), entry.getName());
        c.addAll(arguments);
        return c;
    }

    private static void add(List<String> command, Object... parts) {
        for (Object part : parts) command.add(part.toString());
    }

    private static String both(long limit) { return limit + ":" + limit; }

    /** Distributions keep some Java settings elsewhere, such as /etc. Share exactly those files. */
    private static Set<Path> linkedOutside(Path java) throws IOException {
        var found = new TreeSet<Path>();
        for (String folder : List.of("conf", "lib")) {
            try (var paths = Files.walk(java.resolve(folder), 4)) {
                for (Path path : paths.filter(Files::isSymbolicLink).filter(Files::isRegularFile).toList()) {
                    Path real = path.toRealPath();
                    if (!real.startsWith(java) && !real.startsWith("/usr/lib")) found.add(real);
                }
            }
        }
        return found;
    }

    static Set<Path> classPath() throws IOException {
        try {
            var paths = new LinkedHashSet<Path>();
            for (Class<?> type : Arrays.asList(Sandbox.class, PdfBoxEngine.class, Loader.class,
                    RandomAccessRead.class, TTFParser.class, LogFactory.class))
                paths.add(Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI())
                        .toRealPath());
            return paths;
        } catch (URISyntaxException | RuntimeException e) {
            throw new IOException("Worker classes unavailable", e);
        }
    }

    /** Confirms from outside that the kernel holds the limits. Nothing is sent before this. */
    private static Path limitedGroup(long pid) throws PdfWorker.Failure {
        try {
            String line = Files.readString(Path.of("/proc", Long.toString(pid), "cgroup")).strip();
            if (!line.startsWith("0::/") || line.contains("\n") || line.contains("..")
                    || !line.endsWith(".scope")) throw unavailable();
            Path group = CGROUPS.resolve(line.substring(4));
            if (!group.getFileName().toString().startsWith("goreecloud-pdf-")
                    || !atMost(group.resolve("memory.max"), MEMORY_BYTES)
                    || !atMost(group.resolve("pids.max"), TASKS)) throw unavailable();
            Path swap = group.resolve("memory.swap.max");
            if (Files.exists(swap) && !atMost(swap, 0)) throw unavailable();
            return group;
        } catch (PdfWorker.Failure e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw unavailable();
        }
    }

    private static boolean atMost(Path file, long limit) throws IOException {
        String value = Files.readString(file).strip();
        return value.matches("[0-9]{1,18}") && Long.parseLong(value) <= limit;
    }

    /** Ends every process of the job, not only the first. Returns whether it was interrupted. */
    private static boolean stop(Process child, Path group) throws PdfWorker.Failure {
        boolean interrupted = false;
        if (group == null) group = startedGroup(child.pid());
        child.destroyForcibly();
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (child.isAlive() || populated(group)) {
            if (System.nanoTime() > until) throw new PdfWorker.Failure(PdfWorker.Reason.WORKER_FAILED);
            if (group != null) {
                try { Files.writeString(group.resolve("cgroup.kill"), "1"); }
                catch (IOException ignored) { } // Already gone, or checked again below.
            }
            try { TimeUnit.MILLISECONDS.sleep(5); }
            catch (InterruptedException e) { interrupted = true; }
        }
        return interrupted;
    }

    /** The job's own group if it was created before the job was stopped, otherwise null. */
    private static Path startedGroup(long pid) {
        try { return limitedGroup(pid); }
        catch (PdfWorker.Failure e) { return null; }
    }

    private static boolean populated(Path group) {
        if (group == null) return false;
        try {
            return Files.readString(group.resolve("cgroup.events"), StandardCharsets.US_ASCII)
                    .contains("populated 1");
        } catch (NoSuchFileException e) {
            return false;
        } catch (IOException e) {
            return Files.exists(group); // Removed while it was being read.
        }
    }

    private static <T> T await(CompletableFuture<T> future, long started, long budget,
            BooleanSupplier cancelled) throws PdfWorker.Failure, InterruptedException, ExecutionException {
        while (true) {
            check(started, budget, cancelled);
            try { return future.get(20, TimeUnit.MILLISECONDS); }
            catch (java.util.concurrent.TimeoutException ignored) { }
        }
    }

    static void check(long started, long budget, BooleanSupplier cancelled) throws PdfWorker.Failure {
        if (Thread.currentThread().isInterrupted() || cancelled.getAsBoolean())
            throw new PdfWorker.Failure(PdfWorker.Reason.CANCELLED);
        if (System.nanoTime() - started >= budget)
            throw new PdfWorker.Failure(PdfWorker.Reason.DEADLINE);
    }

    private static PdfWorker.Failure unavailable() {
        return new PdfWorker.Failure(PdfWorker.Reason.SANDBOX_UNAVAILABLE);
    }
}
