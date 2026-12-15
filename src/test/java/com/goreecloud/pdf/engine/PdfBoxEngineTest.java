package com.goreecloud.pdf.engine;

import static org.junit.jupiter.api.Assertions.*;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

class PdfBoxEngineTest {
    private static byte[] save(PDDocument d) throws IOException {
        var out = new ByteArrayOutputStream();
        d.save(out);
        return out.toByteArray();
    }
    private static byte[] sample() throws IOException {
        try (var d = new PDDocument()) {
            d.getDocumentInformation().setTitle("Synthetic test");
            d.getDocumentInformation().setAuthor("Fixture");
            d.addPage(new PDPage(PDRectangle.LETTER));
            d.addPage(new PDPage(PDRectangle.A4));
            try (var content = new PDPageContentStream(d,d.getPage(0))) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA),12);
                content.newLineAtOffset(72,700);
                content.showText("Synthetic fixture");
                content.endText();
            }
            return save(d);
        }
    }
    @Test void inspectionAndHash() throws Exception {
        var bytes=sample();
        var info=PdfBoxEngine.inspect(bytes);
        assertEquals(2,info.pages().size());
        assertEquals("Synthetic test",info.title());
        assertEquals("Fixture",info.author());
        assertEquals(bytes.length,info.byteCount());
        assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)),info.sha256());
        assertThrows(UnsupportedOperationException.class,()->info.pages().clear());
    }
    @Test void originalAndOtherPageUnchanged() throws Exception {
        var source=sample(); var copy=source.clone();
        var result=PdfBoxEngine.rotate(source,1,90);
        assertArrayEquals(copy,source);
        assertEquals(PdfBoxEngine.inspect(source).sha256(),result.originalSha256());
        assertEquals(PdfBoxEngine.inspect(result.bytes()).sha256(),result.outputSha256());
        assertNotEquals(result.originalSha256(),result.outputSha256());
        var info=PdfBoxEngine.inspect(result.bytes());
        assertEquals(90,info.pages().get(0).rotation());
        assertEquals(0,info.pages().get(1).rotation());
        assertEquals("Synthetic test",info.title());
    }
    @Test void textRetainedInSimpleFixture() throws Exception {
        byte[] source=sample();
        try (var a=Loader.loadPDF(source);var b=Loader.loadPDF(PdfBoxEngine.rotate(source,1,180).bytes())) {
            assertEquals(new PDFTextStripper().getText(a),new PDFTextStripper().getText(b));
        }
    }
    @Test void successiveRotationWraps() throws Exception {
        var result=PdfBoxEngine.rotate(sample(),2,270);
        var next=PdfBoxEngine.rotate(result.bytes(),2,90);
        assertEquals(0,PdfBoxEngine.inspect(next.bytes()).pages().get(1).rotation());
    }
    @Test void defensiveOutputCopy() throws Exception {
        var result=PdfBoxEngine.rotate(sample(),1,90);
        byte[] copy=result.bytes(); copy[0]=0;
        assertEquals((byte)'%',result.bytes()[0]);
    }
    @Test void rejectsInvalidInput() {
        assertThrows(IllegalArgumentException.class,()->PdfBoxEngine.inspect(null));
        assertThrows(IllegalArgumentException.class,()->PdfBoxEngine.inspect("not a PDF".getBytes(StandardCharsets.US_ASCII)));
        assertThrows(IllegalArgumentException.class,()->PdfBoxEngine.inspect(new byte[PdfBoxEngine.MAX_INPUT_BYTES+1]));
        assertThrows(IOException.class,()->PdfBoxEngine.inspect("%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII)));
    }
    @Test void rejectsInvalidRotationOrPage() throws Exception {
        var bytes=sample();
        assertThrows(IllegalArgumentException.class,()->PdfBoxEngine.rotate(bytes,0,90));
        assertThrows(IllegalArgumentException.class,()->PdfBoxEngine.rotate(bytes,3,90));
        assertThrows(IllegalArgumentException.class,()->PdfBoxEngine.rotate(bytes,1,45));
    }
    @Test void rejectsFormsForTransformation() throws Exception {
        try (var doc=new PDDocument()) {
            doc.addPage(new PDPage());
            doc.getDocumentCatalog().setAcroForm(new PDAcroForm(doc));
            var bytes=save(doc);
            assertThrows(IOException.class,()->PdfBoxEngine.rotate(bytes,1,90));
        }
    }
    @Test void rejectsEncryptedInput() throws Exception {
        try (var doc=new PDDocument()) {
            doc.addPage(new PDPage());
            var policy=new StandardProtectionPolicy("synthetic-owner","",new AccessPermission());
            policy.setEncryptionKeyLength(128);
            doc.protect(policy);
            assertThrows(IOException.class,()->PdfBoxEngine.inspect(save(doc)));
        }
    }
    @Test void rejectsExcessPageCount() throws Exception {
        try (var doc=new PDDocument()) {
            for(int i=0;i<=PdfBoxEngine.MAX_PAGES;i++) doc.addPage(new PDPage());
            assertThrows(IOException.class,()->PdfBoxEngine.inspect(save(doc)));
        }
    }
    @Test void rejectsOverlongMetadata() throws Exception {
        try (var doc=new PDDocument()) {
            doc.addPage(new PDPage());
            doc.getDocumentInformation().setTitle("x".repeat(4097));
            assertThrows(IOException.class,()->PdfBoxEngine.inspect(save(doc)));
        }
    }
}
