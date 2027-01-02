package com.goreecloud.pdf.engine;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdfparser.PDFStreamParser;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;

/** Builds new documents from existing pages, without anything that those pages do not use. */
final class PageAssembler {
    /** What a page needs to look the same. An unknown entry means that it cannot be copied faithfully. */
    private static final Set<String> COPIED = Set.of("Type", "Contents", "Resources", "MediaBox", "CropBox",
            "BleedBox", "TrimBox", "ArtBox", "Rotate", "UserUnit", "Group");
    /** Previews and private editor data. Left out on purpose: they can show what was removed. */
    private static final Set<String> LEFT_OUT = Set.of("Parent", "Thumb", "PieceInfo", "LastModified", "Tabs");
    /** Resource lists whose entries are chosen by name. */
    private static final Set<String> NAMED = Set.of("Font", "XObject", "ExtGState", "ColorSpace", "Pattern",
            "Shading", "Properties");
    private PageAssembler() {}

    /** Builds a new document, opens it again and compares every page with its source. */
    static byte[] assemble(List<PDPage> sources, float version, PdfBoxEngine.Inspection details, int room)
            throws IOException {
        byte[] result;
        try (var target = new PDDocument()) {
            target.setVersion(version);
            for (PDPage source : sources) target.addPage(copy(source));
            if (details != null) {
                var info = target.getDocumentInformation();
                info.setTitle(details.title());
                info.setAuthor(details.author());
                info.setSubject(details.subject());
            }
            var out = new PdfBoxEngine.BoundedOutput(room);
            target.save(out);
            result = out.bytes();
        }
        try (PDDocument verified = Loader.loadPDF(result)) {
            if (verified.getNumberOfPages() != sources.size())
                throw new IOException("Derivative page count mismatch");
            for (int i = 0; i < sources.size(); i++) {
                PDPage old = sources.get(i), current = verified.getPage(i);
                if (!sameBox(old.getMediaBox(), current.getMediaBox())
                        || !sameBox(old.getCropBox(), current.getCropBox())
                        || old.getRotation() != current.getRotation()
                        || !content(old).equals(content(current)))
                    throw new IOException("Derivative page mismatch");
            }
        }
        return result;
    }

    private static PDPage copy(PDPage source) throws IOException {
        var from = source.getCOSObject();
        var to = new COSDictionary();
        for (COSName key : from.keySet()) {
            if (COPIED.contains(key.getName())) to.setItem(key, from.getItem(key));
            else if (!LEFT_OUT.contains(key.getName()))
                throw new IOException("Unsupported page structure: " + key.getName());
        }
        var page = new PDPage(to);
        // A page can inherit these from the document that it leaves.
        page.setMediaBox(source.getMediaBox());
        page.setCropBox(source.getCropBox());
        page.setRotation(source.getRotation());
        page.setResources(new PDResources(usedResources(source)));
        return page;
    }

    /**
     * Pages often share one list of fonts and images. Only what this page uses may travel with it;
     * otherwise a picture from a removed page would still be inside the new document.
     */
    private static COSDictionary usedResources(PDPage page) throws IOException {
        PDResources all = page.getResources();
        if (all == null) return new COSDictionary();
        var used = new HashSet<COSName>();
        try (var contents = page.getContents()) {
            if (contents != null) collectNames(contents.readAllBytes(), used);
        }
        while (true) {
            COSDictionary kept = only(all.getCOSObject(), used);
            int before = used.size();
            followDrawings(kept, used, Collections.newSetFromMap(new IdentityHashMap<>()));
            if (used.size() == before) return kept;
        }
    }

    private static COSDictionary only(COSDictionary all, Set<COSName> used) {
        var kept = new COSDictionary();
        for (COSName kind : all.keySet()) {
            if (all.getDictionaryObject(kind) instanceof COSDictionary entries && NAMED.contains(kind.getName())) {
                var some = new COSDictionary();
                for (COSName name : entries.keySet())
                    if (used.contains(name)) some.setItem(name, entries.getItem(name));
                if (some.size() > 0) kept.setItem(kind, some);
            } else if (kind.equals(COSName.PROC_SET)) {
                kept.setItem(kind, all.getItem(kind));
            }
        }
        return kept;
    }

    /** Drawings without resources of their own borrow from the page, so their names count as used. */
    private static void followDrawings(COSDictionary resources, Set<COSName> used, Set<COSDictionary> seen)
            throws IOException {
        if (!seen.add(resources)) return;
        for (COSName kind : List.of(COSName.XOBJECT, COSName.PATTERN, COSName.FONT, COSName.EXT_G_STATE)) {
            if (!(resources.getDictionaryObject(kind) instanceof COSDictionary entries)) continue;
            for (COSName name : entries.keySet()) {
                if (!(entries.getDictionaryObject(name) instanceof COSDictionary entry)) continue;
                var drawings = new ArrayList<COSBase>();
                COSDictionary owner = entry;
                if (kind.equals(COSName.FONT)) {
                    if (entry.getDictionaryObject(COSName.CHAR_PROCS) instanceof COSDictionary glyphs)
                        for (COSName glyph : glyphs.keySet()) drawings.add(glyphs.getDictionaryObject(glyph));
                } else if (kind.equals(COSName.EXT_G_STATE)) {
                    if (entry.getDictionaryObject(COSName.SMASK) instanceof COSDictionary mask
                            && mask.getDictionaryObject(COSName.G) instanceof COSStream group) {
                        drawings.add(group);
                        owner = group;
                    }
                } else if (!COSName.IMAGE.equals(entry.getCOSName(COSName.SUBTYPE))) {
                    drawings.add(entry);
                }
                if (owner.getDictionaryObject(COSName.RESOURCES) instanceof COSDictionary own) {
                    followDrawings(own, used, seen);
                } else {
                    for (COSBase drawing : drawings)
                        if (drawing instanceof COSStream stream && seen.add(stream))
                            try (var data = stream.createInputStream()) { collectNames(data.readAllBytes(), used); }
                }
            }
        }
    }

    private static void collectNames(byte[] instructions, Set<COSName> names) throws IOException {
        for (Object token : new PDFStreamParser(instructions).parse())
            if (token instanceof COSName name) names.add(name);
            else if (token instanceof COSDictionary inline) // Marked content and inline pictures.
                for (COSBase value : inline.getValues()) if (value instanceof COSName name) names.add(name);
    }

    private static boolean sameBox(PDRectangle a, PDRectangle b) {
        return a.getLowerLeftX() == b.getLowerLeftX() && a.getLowerLeftY() == b.getLowerLeftY()
                && a.getUpperRightX() == b.getUpperRightX() && a.getUpperRightY() == b.getUpperRightY();
    }

    /** Fingerprint of the page's drawing instructions, independent of how they are compressed. */
    private static String content(PDPage page) throws IOException {
        try (var stream = page.getContents()) {
            if (stream == null) return "";
            var digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            for (int count; (count = stream.read(buffer)) > 0; ) digest.update(buffer, 0, count);
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
