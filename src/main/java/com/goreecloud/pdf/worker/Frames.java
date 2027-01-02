package com.goreecloud.pdf.worker;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/** Several documents in one stream: a count, then each length and its bytes. Nothing may be left over. */
final class Frames {
    private Frames() {}

    static int overhead(int count) { return 4 + 4 * count; }

    static void write(OutputStream stream, List<byte[]> documents) throws IOException {
        var out = new DataOutputStream(stream);
        out.writeInt(documents.size());
        for (byte[] document : documents) {
            out.writeInt(document.length);
            out.write(document);
        }
        out.flush();
    }

    /** Trusts nothing: the other side may be a worker that a document has taken over. */
    static List<byte[]> read(byte[] data, int maxCount) throws IOException {
        var in = ByteBuffer.wrap(data);
        if (in.remaining() < 4) throw new IOException("Incomplete frames");
        int count = in.getInt();
        if (count < 1 || count > maxCount) throw new IOException("Frame count outside limit");
        var documents = new ArrayList<byte[]>();
        for (int i = 0; i < count; i++) {
            if (in.remaining() < 4) throw new IOException("Incomplete frames");
            int length = in.getInt();
            if (length < 0 || length > in.remaining()) throw new IOException("Frame length outside limit");
            byte[] document = new byte[length];
            in.get(document);
            documents.add(document);
        }
        if (in.hasRemaining()) throw new IOException("Unexpected data after the frames");
        return documents;
    }
}
