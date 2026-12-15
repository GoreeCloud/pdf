package com.goreecloud.pdf.layout;
import static org.junit.jupiter.api.Assertions.*;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class LayoutAnalyzerTest {
    @Test void emptyPage() {
        var result = LayoutAnalyzer.analyze(612, List.of());
        assertEquals(List.of(new LayoutAnalyzer.Span(0,612)), result.columns());
        assertTrue(result.gutters().isEmpty());
    }
    @Test void twoColumns() {
        var left = new LayoutAnalyzer.Line(72,208);
        var right = new LayoutAnalyzer.Line(320,540);
        var result = LayoutAnalyzer.analyze(612,List.of(left,right,left,right,left,right));
        assertEquals(2,result.columns().size());
        assertEquals(List.of(new LayoutAnalyzer.Span(276,336)),result.gutters());
    }
    @Test void invalidWidth() {
        for(float value : new float[]{Float.NaN,Float.POSITIVE_INFINITY,0,-1,1_000_001})
            assertThrows(IllegalArgumentException.class,()->LayoutAnalyzer.analyze(value,List.of()));
    }
    @Test void invalidGeometry() {
        for(var line:List.of(new LayoutAnalyzer.Line(-1,10),new LayoutAnalyzer.Line(50,10),
                new LayoutAnalyzer.Line(0,613),new LayoutAnalyzer.Line(Float.NaN,10)))
            assertThrows(IllegalArgumentException.class,()->LayoutAnalyzer.analyze(612,List.of(line)));
        assertThrows(IllegalArgumentException.class,()->LayoutAnalyzer.analyze(612,null));
        assertThrows(IllegalArgumentException.class,()->LayoutAnalyzer.analyze(612,Collections.singletonList(null)));
    }
    @Test void boundAndImmutableResult() {
        assertThrows(IllegalArgumentException.class,()->LayoutAnalyzer.analyze(612,
            Collections.nCopies(100_001,new LayoutAnalyzer.Line(1,2))));
        var result=LayoutAnalyzer.analyze(612,List.of());
        assertThrows(UnsupportedOperationException.class,()->result.columns().clear());
    }
}
