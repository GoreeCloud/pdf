package com.goreecloud.pdf.layout;

import java.util.ArrayList;
import java.util.List;
import stirling.software.SPDF.pdf.parser.PageColumnLayout;

/** Bounded analysis of already-extracted text geometry; never a redaction decision. */
public final class LayoutAnalyzer {
    private static final int MAX_LINES = 100_000;
    private static final float MAX_WIDTH = 1_000_000f;
    private LayoutAnalyzer() {}
    public record Line(float left, float right) {}
    public record Span(float left, float right) {}
    public record Result(List<Span> columns, List<Span> gutters) {
        public Result {
            columns = List.copyOf(columns);
            gutters = List.copyOf(gutters);
        }
    }
    public static Result analyze(float width, List<Line> lines) {
        if (!Float.isFinite(width) || width <= 0 || width > MAX_WIDTH)
            throw new IllegalArgumentException("Invalid page width");
        if (lines == null || lines.size() > MAX_LINES)
            throw new IllegalArgumentException("Invalid line collection");
        var boxes = new ArrayList<float[]>(lines.size());
        for (Line line : lines) {
            if (line == null || !Float.isFinite(line.left()) || !Float.isFinite(line.right())
                    || line.left() < 0 || line.right() < line.left() || line.right() > width)
                throw new IllegalArgumentException("Invalid line geometry");
            boxes.add(new float[]{line.left(), 0, line.right(), 0});
        }
        var layout = PageColumnLayout.fromLineBoxes(boxes, width);
        return new Result(spans(layout.columns()), spans(layout.gutters()));
    }
    private static List<Span> spans(List<float[]> values) {
        return values.stream().map(a -> new Span(a[0], a[1])).toList();
    }
}
