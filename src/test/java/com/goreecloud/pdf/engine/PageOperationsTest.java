package com.goreecloud.pdf.engine;

import static org.junit.jupiter.api.Assertions.*;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

/** Synthetic documents only. */
class PageOperationsTest {
    private static byte[] save(PDDocument d) throws IOException {
        var out=new ByteArrayOutputStream();
        d.save(out);
        return out.toByteArray();
    }
    /** Pages named Page 1, Page 2 and so on, each with its own size and turn, a picture and a drawing. */
    static byte[] sample(String title, int pages) throws IOException {
        try (var d=new PDDocument()) {
            d.getDocumentInformation().setTitle(title);
            for (int i=1;i<=pages;i++) {
                var page=new PDPage(new PDRectangle(300+i,400+i));
                page.setRotation((i%4)*90);
                page.setCropBox(new PDRectangle(5,5,280,380));
                d.addPage(page);
                var picture=new BufferedImage(8,8,BufferedImage.TYPE_INT_RGB);
                for (int x=0;x<8;x++) picture.setRGB(x,x,new Color(20*(i%10),200,x*30).getRGB());
                try (var content=new PDPageContentStream(d,page)) {
                    content.setNonStrokingColor(Color.BLUE);
                    content.addRect(50,50,60,10*(i%20+1));
                    content.fill();
                    content.drawImage(LosslessFactory.createFromImage(d,picture),150,150,60,60);
                    content.beginText();
                    content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA),12);
                    content.newLineAtOffset(40,300);
                    content.showText(title+" Page "+i+".");
                    content.endText();
                }
            }
            return save(d);
        }
    }
    private static List<String> texts(byte[] pdf) throws IOException {
        try (var d=Loader.loadPDF(pdf)) {
            var all=new ArrayList<String>();
            for (int i=1;i<=d.getNumberOfPages();i++) {
                var strip=new PDFTextStripper();
                strip.setStartPage(i); strip.setEndPage(i);
                all.add(strip.getText(d).strip());
            }
            return all;
        }
    }
    private static int[] pixels(byte[] pdf, int page) throws IOException {
        try (var d=Loader.loadPDF(pdf)) {
            var image=new PDFRenderer(d).renderImage(page-1);
            return image.getRGB(0,0,image.getWidth(),image.getHeight(),null,0,image.getWidth());
        }
    }
    /** Every stream in the file, unpacked, so that left-over content cannot hide behind compression. */
    private static String everything(byte[] pdf) throws IOException {
        var all=new StringBuilder(new String(pdf,java.nio.charset.StandardCharsets.ISO_8859_1));
        try (var d=Loader.loadPDF(pdf)) {
            for (var key:d.getDocument().getXrefTable().keySet())
                if (d.getDocument().getObjectFromPool(key).getObject() instanceof COSStream stream)
                    try (var data=stream.createInputStream()) {
                        all.append(new String(data.readAllBytes(),java.nio.charset.StandardCharsets.ISO_8859_1));
                    }
        }
        return all.toString();
    }

    @Test void extractKeepsOrderLookAndOriginal() throws Exception {
        byte[] source=sample("Alpha",5), untouched=source.clone();
        var result=PdfBoxEngine.extract(source,List.of(4,1));
        assertArrayEquals(untouched,source);
        // Compared with the original: text on a turned page is read in pieces, there as well.
        var original=texts(source);
        assertEquals("Alpha Page 4.",original.get(3));
        assertEquals(List.of(original.get(3),original.get(0)),texts(result.bytes()));
        assertArrayEquals(pixels(source,4),pixels(result.bytes(),1));
        assertArrayEquals(pixels(source,1),pixels(result.bytes(),2));
        var details=PdfBoxEngine.inspect(result.bytes());
        assertEquals("Alpha",details.title());
        assertEquals(PdfBoxEngine.inspect(source).sha256(),result.originalSha256());
        assertEquals(details.sha256(),result.outputSha256());
        assertEquals(0,details.pages().get(0).rotation());
        assertEquals(90,details.pages().get(1).rotation());
    }
    @Test void pixelComparisonCanFail() throws Exception {
        byte[] source=sample("Alpha",2);
        assertFalse(Arrays.equals(pixels(source,1),pixels(source,2)));
    }
    @Test void removedPagesAreReallyGone() throws Exception {
        byte[] source;
        try (var d=new PDDocument()) {
            // Both pages share one resource list, as many programs write it.
            var shared=new PDResources();
            var open=new PDFormXObject(new PDStream(d,new java.io.ByteArrayInputStream("0 0 9 9 re f %open-drawing".getBytes())));
            open.setBBox(new PDRectangle(9,9));
            var hidden=new PDFormXObject(new PDStream(d,new java.io.ByteArrayInputStream("0 0 5 5 re f %removed-secret".getBytes())));
            hidden.setBBox(new PDRectangle(9,9));
            shared.put(COSName.getPDFName("Open"),open);
            shared.put(COSName.getPDFName("Hidden"),hidden);
            for (String name:List.of("Open","Hidden")) {
                var page=new PDPage();
                page.setContents(new PDStream(d,new java.io.ByteArrayInputStream(("/"+name+" Do").getBytes())));
                page.setResources(shared);
                d.addPage(page);
            }
            source=save(d);
        }
        assertTrue(everything(source).contains("removed-secret"),"The search itself must work");
        byte[] result=PdfBoxEngine.extract(source,List.of(1)).bytes();
        assertTrue(everything(result).contains("open-drawing"));
        assertFalse(everything(result).contains("removed-secret"));
        assertArrayEquals(pixels(source,1),pixels(result,1));
    }
    @Test void drawingThatBorrowsFromThePageStillWorks() throws Exception {
        byte[] source;
        try (var d=new PDDocument()) {
            var resources=new PDResources();
            var inner=new PDFormXObject(new PDStream(d,new java.io.ByteArrayInputStream("0 0 90 90 re f".getBytes())));
            inner.setBBox(new PDRectangle(90,90));
            var outer=new PDFormXObject(new PDStream(d,new java.io.ByteArrayInputStream("/Inner Do".getBytes())));
            outer.setBBox(new PDRectangle(90,90));
            resources.put(COSName.getPDFName("Inner"),inner);
            resources.put(COSName.getPDFName("Outer"),outer);
            var page=new PDPage();
            page.setContents(new PDStream(d,new java.io.ByteArrayInputStream("/Outer Do".getBytes())));
            page.setResources(resources);
            d.addPage(page);
            source=save(d);
        }
        byte[] result=PdfBoxEngine.extract(source,List.of(1)).bytes();
        try (var d=Loader.loadPDF(result)) {
            assertNotNull(d.getPage(0).getResources().getXObject(COSName.getPDFName("Inner")));
        }
    }
    @Test void splitMakesSeparateDocuments() throws Exception {
        byte[] source=sample("Alpha",5);
        var parts=PdfBoxEngine.split(source,List.of(List.of(1,2),List.of(5),List.of(2)));
        var original=texts(source);
        assertEquals(original.subList(0,2),texts(parts.get(0).bytes()));
        assertEquals(List.of(original.get(4)),texts(parts.get(1).bytes()));
        assertEquals(List.of(original.get(1)),texts(parts.get(2).bytes()));
        assertEquals(5,new java.util.HashSet<>(original).size());
        assertArrayEquals(pixels(source,2),pixels(parts.get(2).bytes(),1));
        assertTrue(everything(source).contains("Alpha Page 1."));
        assertFalse(everything(parts.get(1).bytes()).contains("Alpha Page 1."));
    }
    @Test void splitEveryCoversEachPageOnce() throws Exception {
        byte[] source=sample("Alpha",5);
        var all=new ArrayList<String>();
        var parts=PdfBoxEngine.splitEvery(source,2);
        assertEquals(3,parts.size());
        for (var part:parts) all.addAll(texts(part.bytes()));
        assertEquals(texts(source),all);
        assertEquals(1,PdfBoxEngine.splitEvery(source,500).size());
    }
    @Test void mergeKeepsEveryPageAndFingerprint() throws Exception {
        byte[] a=sample("Alpha",2), b=sample("Beta",3);
        var result=PdfBoxEngine.merge(List.of(b,a,b));
        var expected=new ArrayList<>(texts(b)); expected.addAll(texts(a)); expected.addAll(texts(b));
        assertEquals(expected,texts(result.bytes()));
        assertArrayEquals(pixels(b,3),pixels(result.bytes(),3));
        assertArrayEquals(pixels(a,1),pixels(result.bytes(),4));
        String first=PdfBoxEngine.inspect(b).sha256();
        assertEquals(List.of(first,PdfBoxEngine.inspect(a).sha256(),first),result.originalSha256s());
        assertNull(PdfBoxEngine.inspect(result.bytes()).title());
    }
    @Test void splitThenMergeGivesTheSamePages() throws Exception {
        byte[] source=sample("Alpha",4);
        var parts=PdfBoxEngine.splitEvery(source,1).stream().map(PdfBoxEngine.Derivative::bytes).toList();
        byte[] again=PdfBoxEngine.merge(parts).bytes();
        assertEquals(texts(source),texts(again));
        for (int page=1;page<=4;page++) assertArrayEquals(pixels(source,page),pixels(again,page));
    }
    @Test void wrongSelectionsAreRefused() throws Exception {
        byte[] source=sample("Alpha",2);
        for (List<Integer> pages:List.of(List.<Integer>of(),List.of(0),List.of(3),List.of(1,1)))
            assertThrows(IllegalArgumentException.class,()->PdfBoxEngine.extract(source,pages));
        assertThrows(IllegalArgumentException.class,()->PdfBoxEngine.split(source,List.of()));
        assertThrows(IllegalArgumentException.class,()->PdfBoxEngine.splitEvery(source,0));
        assertThrows(IllegalArgumentException.class,()->PdfBoxEngine.merge(List.of(source)));
    }
    @Test void tooManyPagesAreRefused() throws Exception {
        byte[] many;
        try (var d=new PDDocument()) {
            for (int i=0;i<300;i++) d.addPage(new PDPage());
            many=save(d);
        }
        assertThrows(IOException.class,()->PdfBoxEngine.merge(List.of(many,many)));
    }
    @Test void pagesWithLinksToOtherPagesAreRefused() throws Exception {
        byte[] source;
        try (var d=new PDDocument()) {
            var page=new PDPage();
            d.addPage(page);
            var beads=new COSArray();
            beads.add(new COSString("invented"));
            page.getCOSObject().setItem(COSName.getPDFName("B"),beads);
            source=save(d);
        }
        assertThrows(IOException.class,()->PdfBoxEngine.extract(source,List.of(1)));
        assertThrows(IOException.class,()->PdfBoxEngine.merge(List.of(source,sample("Alpha",1))));
    }
    @Test void previewsAreLeftOut() throws Exception {
        byte[] source;
        try (var d=new PDDocument()) {
            var page=new PDPage();
            d.addPage(page);
            page.getCOSObject().setItem(COSName.getPDFName("PieceInfo"),new COSString("editor-secret"));
            source=save(d);
        }
        assertTrue(everything(source).contains("editor-secret"));
        assertFalse(everything(PdfBoxEngine.extract(source,List.of(1)).bytes()).contains("editor-secret"));
    }
}
