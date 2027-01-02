package com.goreecloud.pdf.worker;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;

/** Plays a taken-over worker: tries to get out of the sandbox and reports what worked. */
public final class SandboxProbe {
    private SandboxProbe() {}
    private interface Attempt { Object run() throws Exception; }
    private static final StringBuilder REPORT = new StringBuilder();
    private static void attempt(String name, Attempt attempt) {
        Object value;
        try { value = attempt.run(); } catch (Exception e) { value = "refused"; }
        REPORT.append(name).append('=').append(value).append('\n');
    }
    public static void main(String[] args) throws Exception {
        var results = Isolation.enter();
        switch (args[0]) {
            case "echo" -> results.write(System.in.readAllBytes());
            case "files" -> {
                for (int i = 1; i < args.length; i++) {
                    Path path = Path.of(args[i]);
                    attempt(args[i], () -> Files.isDirectory(path)
                            ? Files.list(path).count() : Files.readAllBytes(path).length);
                }
            }
            case "write" -> {
                for (String folder : new String[] {"/", "/app", "/app/0", "/usr/lib", "/dev", "/dev/shm",
                        "/proc/sys/kernel", "/tmp"})
                    attempt(folder, () -> {
                        Files.write(Path.of(folder, "probe"), new byte[1], StandardOpenOption.CREATE_NEW);
                        return "written";
                    });
                attempt("fill", () -> {
                    long written = 0;
                    for (int i = 0; i < 100; i++) {
                        try { written += Files.write(Path.of("/tmp/" + i), new byte[1 << 20]) == null ? 0 : 1; }
                        catch (java.io.IOException e) { return written; }
                    }
                    return written;
                });
            }
            case "network" -> {
                int port = Integer.parseInt(args[1]);
                for (String host : new String[] {"127.0.0.1", "192.0.2.1"})
                    attempt(host, () -> {
                        try (var socket = new Socket()) {
                            socket.connect(new InetSocketAddress(host, port), 2000);
                            return "connected";
                        }
                    });
                attempt("name", () -> InetAddress.getByName("example.com"));
            }
            case "view" -> {
                attempt("environment", () -> new java.util.TreeSet<>(System.getenv().keySet()));
                attempt("processes", () -> {
                    try (var all = Files.list(Path.of("/proc"))) {
                        return all.filter(p -> p.getFileName().toString().matches("[0-9]+")).count();
                    }
                });
                attempt("host", () -> Files.readString(Path.of("/proc/sys/kernel/hostname")).strip());
            }
            case "threads" -> {
                var hold = new CountDownLatch(1);
                int count = 0;
                try {
                    for (; count < 1000; count++) {
                        var thread = new Thread(() -> { try { hold.await(); } catch (InterruptedException e) { } });
                        thread.setDaemon(true);
                        thread.start();
                    }
                } catch (OutOfMemoryError e) { /* Expected: no more threads. */ }
                REPORT.append("threads=").append(count).append('\n');
            }
            case "native-memory" -> {
                var field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
                field.setAccessible(true);
                var unsafe = (sun.misc.Unsafe) field.get(null);
                while (true) unsafe.setMemory(unsafe.allocateMemory(16 << 20), 16 << 20, (byte) 1);
            }
            case "heap" -> {
                var kept = new ArrayList<byte[]>();
                while (true) kept.add(new byte[1 << 20]);
            }
            case "flood" -> { while (!results.checkError()) results.write(new byte[1 << 16]); }
            case "children" -> {
                // args[1] only marks the processes, so that the test can find them on the host.
                new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin/java").toString(),
                        "-Xmx16m", "-XX:+UseSerialGC", "-XX:CompressedClassSpaceSize=16m",
                        "-XX:ReservedCodeCacheSize=16m", "-cp", System.getProperty("java.class.path"),
                        Sleeper.class.getName(), args[1]).start();
                results.write('C');
                results.flush();
                Thread.sleep(Long.MAX_VALUE);
            }
            default -> throw new IllegalArgumentException(args[0]);
        }
        results.write(REPORT.toString().getBytes(StandardCharsets.UTF_8));
        results.flush();
        System.exit(0);
    }
    public static final class Sleeper {
        public static void main(String[] args) throws Exception { Thread.sleep(Long.MAX_VALUE); }
    }
    /** A separate supervisor that the test kills without warning. */
    public static final class Supervisor {
        public static void main(String[] args) throws Exception {
            new Sandbox().run(SandboxProbe.class, java.util.List.of("children", args[0]), new byte[0],
                    1024, java.time.Duration.ofSeconds(60), () -> false);
        }
    }
}
