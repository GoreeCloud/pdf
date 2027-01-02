package com.goreecloud.pdf.worker;

import static org.junit.jupiter.api.Assertions.*;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class FramesTest {
    private static byte[] packed(byte[]... documents) throws IOException {
        var out=new ByteArrayOutputStream();
        Frames.write(out,List.of(documents));
        return out.toByteArray();
    }
    @Test void returnsWhatWasPacked() throws Exception {
        byte[] data=packed(new byte[] {1,2},new byte[0],new byte[] {3});
        assertEquals(Frames.overhead(3)+3,data.length);
        var back=Frames.read(data,3);
        assertEquals(3,back.size());
        assertArrayEquals(new byte[] {1,2},back.get(0));
        assertArrayEquals(new byte[] {3},back.get(2));
    }
    @Test void refusesDamagedOrHostileFrames() throws Exception {
        byte[] good=packed(new byte[] {1,2},new byte[] {3});
        for (int length=0;length<good.length;length++) {
            byte[] cut=Arrays.copyOf(good,length);
            assertThrows(IOException.class,()->Frames.read(cut,2),"Cut at "+length);
        }
        assertThrows(IOException.class,()->Frames.read(Arrays.copyOf(good,good.length+1),2));
        assertThrows(IOException.class,()->Frames.read(good,1));
        for (int count:new int[] {0,-1,Integer.MAX_VALUE})
            assertThrows(IOException.class,()->Frames.read(ByteBuffer.allocate(8).putInt(count).array(),500));
        for (int length:new int[] {-1,5,Integer.MAX_VALUE})
            assertThrows(IOException.class,()->Frames.read(ByteBuffer.allocate(12).putInt(1).putInt(length).array(),500));
    }
}
