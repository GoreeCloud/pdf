package com.goreecloud.pdf.worker;

import com.goreecloud.pdf.engine.PdfBoxEngine;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Fixed internal entry point for controlled-input rotation. Not a public CLI. */
public final class PdfWorkerMain {
    private PdfWorkerMain() {}
    public static void main(String[] args) {
        if (args.length != 2) System.exit(2);
        try {
            int page = Integer.parseInt(args[0]), degrees = Integer.parseInt(args[1]);
            byte[] input;
            try (var stream = Files.newInputStream(Path.of("input.pdf"))) {
                input = stream.readNBytes(PdfBoxEngine.MAX_INPUT_BYTES + 1);
            }
            var result = PdfBoxEngine.rotate(input, page, degrees);
            Files.write(Path.of("output.pdf"), result.bytes(), StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE);
        } catch (IllegalArgumentException | IOException e) {
            System.exit(2);
        } catch (RuntimeException | LinkageError e) {
            System.exit(3);
        }
    }
}
