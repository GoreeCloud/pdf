package com.goreecloud.pdf.worker;

import java.io.IOException;
import java.io.PrintStream;
import java.net.NetworkInterface;
import java.nio.file.Files;
import java.nio.file.Path;

/** The worker's own check, made inside the sandbox before it accepts a document. */
final class Isolation {
    private Isolation() {}

    /** Returns the result channel, or ends the process if a protection is missing. */
    static PrintStream enter() {
        PrintStream results = System.out;
        System.setOut(System.err); // A library that prints must not alter the result.
        boolean isolated;
        try { isolated = isolated(); }
        catch (IOException | RuntimeException e) { isolated = false; }
        if (!isolated) System.exit(Sandbox.EXIT_NOT_ISOLATED);
        results.write(Sandbox.READY);
        results.flush();
        return results;
    }

    private static boolean isolated() throws IOException {
        String status = Files.readString(Path.of("/proc/self/status"));
        for (String set : new String[] {"CapInh", "CapPrm", "CapEff", "CapBnd", "CapAmb"})
            if (!status.contains("\n" + set + ":\t0000000000000000\n")) return false;
        if (!status.contains("\nNoNewPrivs:\t1\n")) return false;
        for (NetworkInterface each : NetworkInterface.networkInterfaces().toList())
            if (!each.isLoopback()) return false;
        String limits = Files.readString(Path.of("/proc/self/limits"));
        return Files.notExists(Path.of("/home")) && !Files.isWritable(Path.of("/"))
                && limited(limits, "Max address space", Sandbox.ADDRESS_SPACE_BYTES)
                && limited(limits, "Max cpu time", Sandbox.CPU_SECONDS)
                && limited(limits, "Max file size", Sandbox.TEMPORARY_BYTES)
                && limited(limits, "Max processes", Sandbox.TASKS)
                && limited(limits, "Max open files", Sandbox.OPEN_FILES)
                && limited(limits, "Max core file size", 0);
    }

    private static boolean limited(String limits, String name, long most) {
        for (String line : limits.split("\n")) {
            if (!line.startsWith(name + " ")) continue;
            String[] values = line.substring(name.length()).strip().split("\\s+");
            return values.length > 1 && values[1].matches("[0-9]{1,18}")
                    && Long.parseLong(values[1]) <= most;
        }
        return false;
    }
}
