package com.goreecloud.pdf.worker;

import static org.junit.jupiter.api.Assertions.*;
import com.goreecloud.pdf.engine.PdfBoxEngine;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;

class PdfWorkerTest {
    private byte[] sample() throws Exception {
        try (var doc = new PDDocument(); var out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            doc.addPage(new PDPage());
            doc.save(out);
            return out.toByteArray();
        }
    }
    private void clean() throws Exception { SandboxTest.assertNoJobLeft(); }
    @Test void actualSubprocessRotationAndCleanup() throws Exception {
        byte[] source=sample(), original=source.clone();
        var result=new PdfWorker().rotate(source,2,90,Duration.ofSeconds(15),()->false);
        assertArrayEquals(original,source);
        assertEquals(PdfBoxEngine.inspect(source).sha256(),result.originalSha256());
        assertEquals(PdfBoxEngine.inspect(result.bytes()).sha256(),result.outputSha256());
        assertEquals(0,PdfBoxEngine.inspect(result.bytes()).pages().get(0).rotation());
        assertEquals(90,PdfBoxEngine.inspect(result.bytes()).pages().get(1).rotation());
        clean();
    }
    @Test void preCancelled() throws Exception {
        var failure=assertThrows(PdfWorker.Failure.class,()->new PdfWorker()
                .rotate(sample(),1,90,Duration.ofSeconds(10),()->true));
        assertEquals(PdfWorker.Reason.CANCELLED,failure.reason()); clean();
    }
    @Test void cancelAfterLaunchAndRecover() throws Exception {
        var checks=new AtomicInteger();
        var failure=assertThrows(PdfWorker.Failure.class,()->new PdfWorker()
                .rotate(sample(),1,90,Duration.ofSeconds(15),()->checks.incrementAndGet()>=3));
        assertEquals(PdfWorker.Reason.CANCELLED,failure.reason());
        assertTrue(checks.get()>=3); clean();
        assertNotNull(new PdfWorker().rotate(sample(),1,90,Duration.ofSeconds(15),()->false));
        clean();
    }
    @Test void deadlineAndCleanup() throws Exception {
        byte[] bytes=sample();
        var failure=assertThrows(PdfWorker.Failure.class,()->new PdfWorker()
                .rotate(bytes,1,90,Duration.ofMillis(10),()->false));
        assertEquals(PdfWorker.Reason.DEADLINE,failure.reason()); clean();
    }
    @Test void invalidPdfWorkerRejection() throws Exception {
        byte[] bytes="%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII);
        var failure=assertThrows(PdfWorker.Failure.class,()->new PdfWorker()
                .rotate(bytes,1,90,Duration.ofSeconds(15),()->false));
        assertEquals(PdfWorker.Reason.REJECTED,failure.reason()); clean();
    }
    @Test void pageOutsideDocumentRejected() throws Exception {
        var failure=assertThrows(PdfWorker.Failure.class,()->new PdfWorker()
                .rotate(sample(),3,90,Duration.ofSeconds(15),()->false));
        assertEquals(PdfWorker.Reason.REJECTED,failure.reason()); clean();
    }
    @Test void invalidRequestRejectedBeforeProcess() throws Exception {
        var worker=new PdfWorker();
        assertThrows(PdfWorker.Failure.class,()->worker.rotate(new byte[PdfBoxEngine.MAX_INPUT_BYTES+1],
                1,90,Duration.ofSeconds(15),()->false));
        assertThrows(IllegalArgumentException.class,()->worker.rotate(sample(),1,90,Duration.ofSeconds(61),()->false));
        clean();
    }
    @Test void largestAcceptedInputFitsTheLimits() throws Exception {
        byte[] small=sample(), large=java.util.Arrays.copyOf(small,PdfBoxEngine.MAX_INPUT_BYTES);
        // Padding after the end marker: the full size travels both ways of the limits.
        java.util.Arrays.fill(large,small.length,large.length,(byte)'\n');
        var result=new PdfWorker().rotate(large,1,180,Duration.ofSeconds(30),()->false);
        assertEquals(180,PdfBoxEngine.inspect(result.bytes()).pages().get(0).rotation());
        clean();
    }
    @Test void concurrentJobsKeepSeparateDerivatives() throws Exception {
        var worker=new PdfWorker();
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
    @Test void extractSplitAndMergeInTheSandbox() throws Exception {
        var worker=new PdfWorker();
        byte[] source=sample();
        var turned=worker.rotate(source,2,90,Duration.ofSeconds(15),()->false).bytes();
        var swapped=worker.extract(turned,java.util.List.of(2,1),Duration.ofSeconds(15),()->false);
        assertEquals(PdfBoxEngine.inspect(turned).sha256(),swapped.originalSha256());
        var pages=PdfBoxEngine.inspect(swapped.bytes()).pages();
        assertEquals(90,pages.get(0).rotation());
        assertEquals(0,pages.get(1).rotation());
        var parts=worker.splitEvery(turned,1,Duration.ofSeconds(15),()->false);
        assertEquals(2,parts.size());
        var chosen=worker.split(turned,java.util.List.of(java.util.List.of(2),java.util.List.of(1,2)),
                Duration.ofSeconds(15),()->false);
        assertEquals(1,PdfBoxEngine.inspect(chosen.get(0).bytes()).pages().size());
        assertEquals(2,PdfBoxEngine.inspect(chosen.get(1).bytes()).pages().size());
        var merged=worker.merge(java.util.List.of(parts.get(1).bytes(),parts.get(0).bytes(),source),
                Duration.ofSeconds(15),()->false);
        assertEquals(4,PdfBoxEngine.inspect(merged.bytes()).pages().size());
        assertEquals(java.util.List.of(parts.get(1).outputSha256(),parts.get(0).outputSha256(),
                PdfBoxEngine.inspect(source).sha256()),merged.originalSha256s());
        assertEquals(PdfBoxEngine.inspect(merged.bytes()).sha256(),merged.outputSha256());
        clean();
    }
    @Test void wrongPageOperationsAreRejected() throws Exception {
        var worker=new PdfWorker();
        byte[] source=sample();
        var limit=Duration.ofSeconds(15);
        for (var pages:java.util.List.of(java.util.List.<Integer>of(),java.util.List.of(0),
                java.util.List.of(1,1),java.util.List.of(3)))
            assertEquals(PdfWorker.Reason.REJECTED,assertThrows(PdfWorker.Failure.class,
                    ()->worker.extract(source,pages,limit,()->false)).reason());
        assertEquals(PdfWorker.Reason.REJECTED,assertThrows(PdfWorker.Failure.class,
                ()->worker.merge(java.util.List.of(source),limit,()->false)).reason());
        byte[] half=java.util.Arrays.copyOf(source,PdfBoxEngine.MAX_INPUT_BYTES/2+1);
        assertEquals(PdfWorker.Reason.REJECTED,assertThrows(PdfWorker.Failure.class,
                ()->worker.merge(java.util.List.of(half,half),limit,()->false)).reason());
        clean();
    }
}
