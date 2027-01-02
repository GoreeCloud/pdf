package com.goreecloud.pdf.engine;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.TreeSet;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;

/**
 * Development-only PDF operations on controlled inputs.
 * Input/output byte and page limits are not a parser sandbox.
 */
public final class PdfBoxEngine {
    public static final int MAX_INPUT_BYTES = 16 * 1024 * 1024;
    public static final int MAX_OUTPUT_BYTES = 32 * 1024 * 1024;
    public static final int MAX_PAGES = 500;
    public static final int MAX_MERGE = 50;
    private static final int MAX_METADATA = 4096;
    private PdfBoxEngine() {}

    public record Page(int number, float width, float height, int rotation) {}
    public record Inspection(String sha256, int byteCount, float pdfVersion,
                             String title, String author, String subject, List<Page> pages) {
        public Inspection { pages = List.copyOf(pages); }
    }
    public record Derivative(String originalSha256, String outputSha256, byte[] bytes) {
        public Derivative { bytes = bytes.clone(); }
        @Override public byte[] bytes() { return bytes.clone(); }
    }

    /** One document made from several. The fingerprints of the originals keep their order. */
    public record Merged(List<String> originalSha256s, String outputSha256, byte[] bytes) {
        public Merged { originalSha256s = List.copyOf(originalSha256s); bytes = bytes.clone(); }
        @Override public byte[] bytes() { return bytes.clone(); }
    }

    public static Inspection inspect(byte[] input) throws IOException {
        byte[] source = checkedCopy(input);
        try (PDDocument doc = Loader.loadPDF(source)) {
            return describe(doc, source);
        }
    }

    /** Rotate one 1-based page; return a separate, re-opened derivative. */
    public static Derivative rotate(byte[] input, int pageNumber, int clockwise) throws IOException {
        if (clockwise != 90 && clockwise != 180 && clockwise != 270)
            throw new IllegalArgumentException("Rotation must be 90, 180 or 270 degrees");
        byte[] source = checkedCopy(input);
        Inspection before;
        byte[] result;
        try (PDDocument doc = Loader.loadPDF(source)) {
            before = describe(doc, source);
            if (pageNumber < 1 || pageNumber > before.pages().size())
                throw new IllegalArgumentException("Page number outside document");
            requireSimple(doc);
            PDPage page = doc.getPage(pageNumber - 1);
            page.setRotation((page.getRotation() + clockwise) % 360);
            BoundedOutput out = new BoundedOutput(MAX_OUTPUT_BYTES);
            doc.save(out);
            result = out.bytes();
        }
        try (PDDocument verified = Loader.loadPDF(result)) {
            Inspection after = describe(verified, result);
            if (after.pages().size() != before.pages().size())
                throw new IOException("Derivative page count mismatch");
            for (int i = 0; i < before.pages().size(); i++) {
                Page old = before.pages().get(i), current = after.pages().get(i);
                int expected = i == pageNumber - 1 ? (old.rotation() + clockwise) % 360 : old.rotation();
                if (old.width() != current.width() || old.height() != current.height()
                        || current.rotation() != expected)
                    throw new IOException("Derivative page geometry mismatch");
            }
            return new Derivative(before.sha256(), after.sha256(), result);
        }
    }

    /** Copy the given 1-based pages, in the given order, into one new document. */
    public static Derivative extract(byte[] input, List<Integer> pages) throws IOException {
        return split(input, List.of(pages)).get(0);
    }

    /** Make one new document for each list of 1-based pages. A page may be in several documents. */
    public static List<Derivative> split(byte[] input, List<List<Integer>> parts) throws IOException {
        if (parts.isEmpty() || parts.size() > MAX_PAGES)
            throw new IllegalArgumentException("Number of parts outside limit");
        byte[] source = checkedCopy(input);
        try (PDDocument doc = Loader.loadPDF(source)) {
            Inspection before = describe(doc, source);
            requireSimple(doc);
            for (List<Integer> part : parts) checkSelection(part, before.pages().size());
            var results = new ArrayList<Derivative>();
            int room = MAX_OUTPUT_BYTES;
            for (List<Integer> part : parts) {
                var pages = new ArrayList<PDPage>();
                for (int number : part) pages.add(doc.getPage(number - 1));
                byte[] result = PageAssembler.assemble(pages, doc.getVersion(), before, room);
                room -= result.length;
                results.add(new Derivative(before.sha256(), digest(result), result));
            }
            return results;
        }
    }

    /** Make one new document for every group of so many pages. The last one may be shorter. */
    public static List<Derivative> splitEvery(byte[] input, int pagesPerPart) throws IOException {
        if (pagesPerPart < 1 || pagesPerPart > MAX_PAGES)
            throw new IllegalArgumentException("Pages per part outside limit");
        int count = inspect(input).pages().size();
        var parts = new ArrayList<List<Integer>>();
        for (int first = 1; first <= count; first += pagesPerPart) {
            var part = new ArrayList<Integer>();
            for (int page = first; page < first + pagesPerPart && page <= count; page++) part.add(page);
            parts.add(part);
        }
        return split(input, parts);
    }

    /** Join whole documents in the given order. The result has no title, author or subject. */
    public static Merged merge(List<byte[]> inputs) throws IOException {
        if (inputs.size() < 2 || inputs.size() > MAX_MERGE)
            throw new IllegalArgumentException("Number of documents outside limit");
        long total = 0;
        for (byte[] input : inputs) total += input == null ? 0 : input.length;
        if (total > MAX_INPUT_BYTES) throw new IllegalArgumentException("PDF input size outside limit");
        var open = new ArrayList<PDDocument>();
        try {
            var originals = new ArrayList<String>();
            var pages = new ArrayList<PDPage>();
            float version = 0;
            for (byte[] input : inputs) {
                byte[] source = checkedCopy(input);
                PDDocument doc = Loader.loadPDF(source);
                open.add(doc);
                originals.add(describe(doc, source).sha256());
                requireSimple(doc);
                version = Math.max(version, doc.getVersion());
                for (PDPage page : doc.getPages()) pages.add(page);
                if (pages.size() > MAX_PAGES) throw new IOException("PDF page count outside limit");
            }
            byte[] result = PageAssembler.assemble(pages, version, null, MAX_OUTPUT_BYTES);
            return new Merged(originals, digest(result), result);
        } finally {
            for (PDDocument doc : open) doc.close();
        }
    }

    private static void checkSelection(List<Integer> pages, int count) {
        if (pages.isEmpty()) throw new IllegalArgumentException("No pages selected");
        var seen = new TreeSet<Integer>();
        for (int page : pages)
            if (page < 1 || page > count || !seen.add(page))
                throw new IllegalArgumentException("Page outside document or selected twice");
    }

    private static byte[] checkedCopy(byte[] input) {
        if (input == null || input.length < 5 || input.length > MAX_INPUT_BYTES)
            throw new IllegalArgumentException("PDF input size outside limit");
        byte[] copy = input.clone();
        if (copy[0] != '%' || copy[1] != 'P' || copy[2] != 'D' || copy[3] != 'F' || copy[4] != '-')
            throw new IllegalArgumentException("Expected PDF header");
        return copy;
    }

    private static Inspection describe(PDDocument doc, byte[] bytes) throws IOException {
        if (doc.isEncrypted()) throw new IOException("Encrypted documents not supported");
        int count = doc.getNumberOfPages();
        if (count < 1 || count > MAX_PAGES) throw new IOException("PDF page count outside limit");
        var pages = new ArrayList<Page>(count);
        for (int i = 0; i < count; i++) {
            PDPage page = doc.getPage(i);
            var box = page.getMediaBox();
            float width = box.getWidth(), height = box.getHeight();
            if (!Float.isFinite(width) || !Float.isFinite(height) || width <= 0 || height <= 0)
                throw new IOException("Invalid page geometry");
            pages.add(new Page(i + 1, width, height, page.getRotation()));
        }
        var info = doc.getDocumentInformation();
        return new Inspection(digest(bytes), bytes.length, doc.getVersion(), bounded(info.getTitle()),
                bounded(info.getAuthor()), bounded(info.getSubject()), pages);
    }

    private static String bounded(String text) throws IOException {
        if (text != null && text.length() > MAX_METADATA)
            throw new IOException("Metadata exceeds supported limit");
        return text;
    }

    private static void requireSimple(PDDocument doc) throws IOException {
        var catalog = doc.getDocumentCatalog().getCOSObject();
        for (String key : List.of("AcroForm", "Perms", "StructTreeRoot", "Names", "OpenAction",
                "AA", "AF", "Collection", "Outlines", "OCProperties")) {
            if (catalog.containsKey(COSName.getPDFName(key)))
                throw new IOException("Unsupported document structure: " + key);
        }
        if (!doc.getSignatureDictionaries().isEmpty())
            throw new IOException("Signed documents not supported");
        for (PDPage page : doc.getPages()) {
            var dict = page.getCOSObject();
            for (String key : List.of("Annots", "AA", "AF", "StructParents"))
                if (dict.containsKey(COSName.getPDFName(key)))
                    throw new IOException("Unsupported page structure: " + key);
        }
    }

    private static String digest(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    static final class BoundedOutput extends OutputStream {
        private final ByteArrayOutputStream data = new ByteArrayOutputStream();
        private final int limit;
        BoundedOutput(int limit) { this.limit = limit; }
        private void check(int count) throws IOException {
            if (count > limit - data.size()) throw new IOException("Derivative exceeds byte limit");
        }
        @Override public void write(int value) throws IOException {
            check(1); data.write(value);
        }
        @Override public void write(byte[] bytes, int offset, int count) throws IOException {
            java.util.Objects.checkFromIndexSize(offset, count, bytes.length);
            check(count); data.write(bytes, offset, count);
        }
        byte[] bytes() { return data.toByteArray(); }
    }
}
