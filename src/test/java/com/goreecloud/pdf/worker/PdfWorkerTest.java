package com.goreecloud.pdf.worker;

import static org.junit.jupiter.api.Assertions.*;
import com.goreecloud.pdf.engine.PdfBoxEngine;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PdfWorkerTest {
    @TempDir Path root;
    private byte[] sample() throws Exception {
        try (var doc = new PDDocument(); var out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            doc.addPage(new PDPage());
            doc.save(out);
            return out.toByteArray();
        }
    }
    private void clean() throws Exception {
        try (var files = Files.list(root)) { assertEquals(0, files.count()); }
    }
    @Test void actualSubprocessRotationAndCleanup() throws Exception {
        byte[] source=sample(), original=source.clone();
        var result=new PdfWorker(root).rotate(source,2,90,Duration.ofSeconds(15),()->false);
        assertArrayEquals(original,source);
        assertEquals(PdfBoxEngine.inspect(source).sha256(),result.originalSha256());
        assertEquals(PdfBoxEngine.inspect(result.bytes()).sha256(),result.outputSha256());
        assertEquals(0,PdfBoxEngine.inspect(result.bytes()).pages().get(0).rotation());
        assertEquals(90,PdfBoxEngine.inspect(result.bytes()).pages().get(1).rotation());
        clean();
    }
    @Test void preCancelled() throws Exception {
        var failure=assertThrows(PdfWorker.Failure.class,()->new PdfWorker(root)
                .rotate(sample(),1,90,Duration.ofSeconds(10),()->true));
        assertEquals(PdfWorker.Reason.CANCELLED,failure.reason()); clean();
    }
    @Test void cancelAfterLaunchAndRecover() throws Exception {
        var checks=new AtomicInteger();
        var failure=assertThrows(PdfWorker.Failure.class,()->new PdfWorker(root)
                .rotate(sample(),1,90,Duration.ofSeconds(15),()->checks.incrementAndGet()>=3));
        assertEquals(PdfWorker.Reason.CANCELLED,failure.reason());
        assertTrue(checks.get()>=3); clean();
        assertNotNull(new PdfWorker(root).rotate(sample(),1,90,Duration.ofSeconds(15),()->false));
        clean();
    }
    @Test void deadlineAndCleanup() throws Exception {
        byte[] bytes=sample();
        var failure=assertThrows(PdfWorker.Failure.class,()->new PdfWorker(root)
                .rotate(bytes,1,90,Duration.ofMillis(10),()->false));
        assertEquals(PdfWorker.Reason.DEADLINE,failure.reason()); clean();
    }
    @Test void invalidPdfWorkerRejection() throws Exception {
        byte[] bytes="%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII);
        var failure=assertThrows(PdfWorker.Failure.class,()->new PdfWorker(root)
                .rotate(bytes,1,90,Duration.ofSeconds(15),()->false));
        assertEquals(PdfWorker.Reason.REJECTED,failure.reason()); clean();
    }
    @Test void pageOutsideDocumentRejected() throws Exception {
        var failure=assertThrows(PdfWorker.Failure.class,()->new PdfWorker(root)
                .rotate(sample(),3,90,Duration.ofSeconds(15),()->false));
        assertEquals(PdfWorker.Reason.REJECTED,failure.reason()); clean();
    }
    @Test void invalidRequestRejectedBeforeProcess() throws Exception {
        var worker=new PdfWorker(root);
        assertThrows(PdfWorker.Failure.class,()->worker.rotate(new byte[PdfBoxEngine.MAX_INPUT_BYTES+1],
                1,90,Duration.ofSeconds(15),()->false));
        assertThrows(IllegalArgumentException.class,()->worker.rotate(sample(),1,90,Duration.ofSeconds(61),()->false));
        clean();
    }
    @Test void symlinkScratchRootRejected() throws Exception {
        Path nested=Files.createDirectory(root.resolve("real"));
        Path link=Files.createSymbolicLink(root.resolve("link"),nested);
        var failure=assertThrows(PdfWorker.Failure.class,()->new PdfWorker(link)
                .rotate(sample(),1,90,Duration.ofSeconds(15),()->false));
        assertEquals(PdfWorker.Reason.IO_FAILURE,failure.reason());
        try(var files=Files.list(nested)){assertEquals(0,files.count());}
    }
    @Test void privateScratchAndCleanup() throws Exception {
        var calls=new AtomicInteger();
        var observed=new java.util.concurrent.atomic.AtomicBoolean();
        new PdfWorker(root).rotate(sample(),1,90,Duration.ofSeconds(15),()->{
            if(calls.incrementAndGet()==2) {
                try(var paths=Files.list(root)) {
                    Path scratch=paths.findFirst().orElseThrow();
                    assertEquals(java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"),
                            Files.getPosixFilePermissions(scratch));
                    assertTrue(Files.isRegularFile(scratch.resolve("input.pdf")));
                    observed.set(true);
                } catch(java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
            }
            return false;
        });
        assertTrue(observed.get()); clean();
    }
    @Test void concurrentJobsKeepSeparateDerivatives() throws Exception {
        var worker=new PdfWorker(root);
        byte[] bytes=sample();
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var a=pool.submit(()->worker.rotate(bytes,1,90,Duration.ofSeconds(15),()->false));
            var b=pool.submit(()->worker.rotate(bytes,2,270,Duration.ofSeconds(15),()->false));
            var first=PdfBoxEngine.inspect(a.get(20,java.util.concurrent.TimeUnit.SECONDS).bytes());
            var second=PdfBoxEngine.inspect(b.get(20,java.util.concurrent.TimeUnit.SECONDS).bytes());
            assertEquals(90,first.pages().get(0).rotation());
            assertEquals(0,first.pages().get(1).rotation());
            assertEquals(0,second.pages().get(0).rotation());
            assertEquals(270,second.pages().get(1).rotation());
        }
        clean();
    }
}
