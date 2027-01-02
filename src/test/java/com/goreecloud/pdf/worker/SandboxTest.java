package com.goreecloud.pdf.worker;

import static org.junit.jupiter.api.Assertions.*;
import com.goreecloud.pdf.worker.PdfWorker.Reason;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Attacks the real sandbox. A host without one fails these tests; they are never skipped. */
class SandboxTest {
    private static final Path SYSTEMD=Path.of("/usr/bin/systemd-run"), BWRAP=Path.of("/usr/bin/bwrap"),
            PRLIMIT=Path.of("/usr/bin/prlimit");
    private static final Duration LONG=Duration.ofSeconds(30);
    @TempDir Path root;

    /** Host processes whose command line or control group holds the text. */
    private static long hostProcesses(String file, String text) throws Exception {
        try (var all=Files.list(Path.of("/proc"))) {
            return all.filter(p->p.getFileName().toString().matches("[0-9]+")).filter(p->{
                try { return Files.readString(p.resolve(file),StandardCharsets.ISO_8859_1).contains(text); }
                catch (java.io.IOException e) { return false; }
            }).count();
        }
    }
    private static void assertSoonGone(String file, String text) throws Exception {
        long until=System.nanoTime()+Duration.ofSeconds(5).toNanos();
        while (hostProcesses(file,text)>0) {
            assertTrue(System.nanoTime()<until,"A process outlived its job");
            Thread.sleep(20);
        }
    }
    static void assertNoJobLeft() throws Exception { assertEquals(0,hostProcesses("cgroup","/goreecloud-pdf-")); }
    private static Sandbox.Result probe(String... args) throws Exception {
        return new Sandbox().run(SandboxProbe.class,List.of(args),new byte[0],1<<20,LONG,()->false);
    }
    private static Map<String,String> report(String... args) throws Exception {
        var result=probe(args);
        assertEquals(0,result.exit());
        var values=new TreeMap<String,String>();
        for (String line:new String(result.output(),StandardCharsets.UTF_8).split("\n")) {
            int split=line.indexOf('=');
            values.put(line.substring(0,split),line.substring(split+1));
        }
        assertNoJobLeft();
        return values;
    }
    private static Reason reason(Sandbox sandbox, List<String> args, Duration deadline, BooleanSupplier cancelled) {
        return assertThrows(PdfWorker.Failure.class,()->sandbox.run(SandboxProbe.class,args,new byte[0],
                1<<20,deadline,cancelled)).reason();
    }
    private static String classes() throws Exception {
        return String.join(java.io.File.pathSeparator,Sandbox.classPath().stream().map(Path::toString).toList());
    }
    private Path script(String text) throws Exception {
        return Files.writeString(Files.createFile(root.resolve("tool-"+UUID.randomUUID()),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))),text);
    }

    @Test void passesBytesUnchanged() throws Exception {
        byte[] data=new byte[300_000];
        new java.util.Random(7).nextBytes(data);
        var result=new Sandbox().run(SandboxProbe.class,List.of("echo"),data,data.length,LONG,()->false);
        assertEquals(0,result.exit());
        assertArrayEquals(data,result.output());
        assertNoJobLeft();
    }
    @Test void hostFilesAreInvisible() throws Exception {
        Path secret=Files.writeString(root.resolve("secret.txt"),"invented secret");
        var seen=report("files",secret.toString(),root.toString(),System.getProperty("user.home"),
                "/home","/root","/etc/passwd","/etc/ssh","/run","/var","/sys","/usr/bin/bash","/usr/lib");
        assertNotEquals("refused",seen.remove("/usr/lib"),"The probe itself must be able to see");
        seen.forEach((path,value)->assertEquals("refused",value,path));
    }
    @Test void onlyTheSmallTemporaryFolderIsWritable() throws Exception {
        var tried=report("write");
        assertEquals("written",tried.remove("/tmp"));
        long megabytes=Long.parseLong(tried.remove("fill"));
        assertTrue(megabytes>=16&&megabytes<=32,"Filled "+megabytes);
        tried.forEach((path,value)->assertEquals("refused",value,path));
    }
    @Test void networkIsUnreachable() throws Exception {
        try (var server=new ServerSocket(0,5,InetAddress.getLoopbackAddress())) {
            // The listener really works from the host, so a refusal inside means something.
            try (var check=new java.net.Socket(server.getInetAddress(),server.getLocalPort());
                    var accepted=server.accept()) { assertTrue(accepted.isConnected()); }
            report("network",Integer.toString(server.getLocalPort()))
                    .forEach((host,value)->assertEquals("refused",value,host));
            server.setSoTimeout(200);
            assertThrows(SocketTimeoutException.class,server::accept);
        }
    }
    @Test void hostEnvironmentAndProcessesAreInvisible() throws Exception {
        var view=report("view");
        assertEquals("[PWD]",view.get("environment"));
        assertEquals("pdf",view.get("host"));
        assertTrue(Integer.parseInt(view.get("processes"))<=3);
    }
    @Test void threadsAreLimited() throws Exception {
        int threads=Integer.parseInt(report("threads").get("threads"));
        assertTrue(threads>0&&threads<Sandbox.TASKS,"Started "+threads);
    }
    @Test void nativeMemoryIsLimited() throws Exception {
        assertEquals(137,probe("native-memory").exit());
        assertNoJobLeft();
    }
    @Test void heapIsLimited() throws Exception {
        assertEquals(Sandbox.EXIT_RESOURCE,probe("heap").exit());
        assertNoJobLeft();
    }
    @Test void endlessOutputIsCutOff() throws Exception {
        assertEquals(Reason.WORKER_FAILED,reason(new Sandbox(),List.of("flood"),LONG,()->false));
        assertNoJobLeft();
    }
    @Test void deadlineEndsTheWholeProcessTree() throws Exception {
        String mark="mark-"+UUID.randomUUID();
        var most=new AtomicReference<>(0L);
        assertEquals(Reason.DEADLINE,reason(new Sandbox(),List.of("children",mark),Duration.ofSeconds(5),()->{
            try { most.accumulateAndGet(hostProcesses("cmdline","Sleeper\0"+mark),Math::max); }
            catch (Exception e) { throw new AssertionError(e); }
            return false;
        }));
        assertEquals(1,most.get(),"The grandchild must really have run");
        assertEquals(0,hostProcesses("cmdline",mark));
        assertNoJobLeft();
    }
    @Test void killedSupervisorLeavesNothingBehind() throws Exception {
        String mark="mark-"+UUID.randomUUID();
        var supervisor=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin/java").toString(),
                "-cp",classes(),SandboxProbe.Supervisor.class.getName(),mark)
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try {
            long until=System.nanoTime()+LONG.toNanos();
            while (hostProcesses("cmdline","Sleeper\0"+mark)==0) {
                assertTrue(supervisor.isAlive()&&System.nanoTime()<until,"The job never started");
                Thread.sleep(20);
            }
        } finally { supervisor.destroyForcibly().waitFor(); }
        assertSoonGone("cmdline",mark);
        assertSoonGone("cgroup","/goreecloud-pdf-");
    }
    @Test void missingToolMeansNoWork() throws Exception {
        Path none=root.resolve("none");
        for (var sandbox:List.of(new Sandbox(none,BWRAP,PRLIMIT),new Sandbox(SYSTEMD,none,PRLIMIT),
                new Sandbox(SYSTEMD,BWRAP,none)))
            assertEquals(Reason.SANDBOX_UNAVAILABLE,reason(sandbox,List.of("echo"),LONG,()->false));
        byte[] pdf="%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII);
        assertEquals(Reason.SANDBOX_UNAVAILABLE,assertThrows(PdfWorker.Failure.class,()->
                new PdfWorker(new Sandbox(none,BWRAP,PRLIMIT)).rotate(pdf,1,90,LONG,()->false)).reason());
    }
    @Test void missingHostLimitsMeanNoWork() throws Exception {
        // Starts the same sandbox, but without the control group that holds the limits.
        Path fake=script("#!/bin/sh\nwhile [ \"$1\" != -- ]; do shift; done\nshift\nexec \"$@\"\n");
        assertEquals(Reason.SANDBOX_UNAVAILABLE,reason(new Sandbox(fake,BWRAP,PRLIMIT),List.of("echo"),LONG,()->false));
    }
    @Test void sharedNetworkMeansNoWork() throws Exception {
        // Starts the same sandbox, but leaves the host network in place.
        Path fake=script("#!/bin/sh\nfor a; do shift; case $a in --share-net|--unshare-net) ;; *) set -- \"$@\" \"$a\";; esac; done\nexec "+BWRAP+" \"$@\"\n");
        assertEquals(Reason.SANDBOX_UNAVAILABLE,reason(new Sandbox(SYSTEMD,fake,PRLIMIT),List.of("echo"),LONG,()->false));
    }
    @Test void workerRefusesToRunOutsideTheSandbox() throws Exception {
        var child=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin/java").toString(),
                "-cp",classes(),PdfWorkerMain.class.getName(),"1","90")
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        assertEquals(0,child.getInputStream().readAllBytes().length);
        assertEquals(Sandbox.EXIT_NOT_ISOLATED,child.waitFor());
    }
    @Test void virtualThreadIsRefused() throws Exception {
        var seen=new AtomicReference<Throwable>();
        Thread.ofVirtual().start(()->{
            try { probe("echo"); } catch (Throwable e) { seen.set(e); }
        }).join();
        assertInstanceOf(IllegalStateException.class,seen.get());
    }
}
